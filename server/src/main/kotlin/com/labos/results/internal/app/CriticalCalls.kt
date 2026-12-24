package com.labos.results.internal.app

import com.labos.identity.Practitioners
import com.labos.platform.ActorContext
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.Entitlements
import com.labos.platform.Ids
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import com.labos.platform.Sites
import com.labos.platform.TenantContext
import com.labos.platform.nowMicros
import com.labos.results.events.CriticalCallLogged
import com.labos.results.internal.ResultsFeatures
import com.labos.results.internal.ResultsPermissions
import com.labos.results.internal.db.CriticalAlertRepository
import com.labos.results.internal.db.TestResultRepository
import com.labos.results.internal.domain.AlertClosed
import com.labos.results.internal.domain.AlertClosure
import com.labos.results.internal.domain.AlertStatus
import com.labos.results.internal.domain.CallDetails
import com.labos.results.internal.domain.CallForm
import com.labos.results.internal.domain.ContactForm
import com.labos.results.internal.domain.CriticalAlert
import com.labos.results.internal.domain.CriticalAlertId
import com.labos.results.internal.domain.CriticalCall
import com.labos.results.internal.domain.CriticalPolicy
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Duration

/** An alert as the board shows it: where it stands now, with its test result, visit and version. */
internal data class AlertRecord(
    val alert: CriticalAlert,
    val status: AlertStatus,
    val test: TestResultRecord,
    /** The alert whose call this one corrects, with its calls, when it asks for a call back (ADR-105). */
    val corrected: CriticalAlert? = null,
    /** The doctor who referred the patient, to phone about an open alert; null when none did (ADR-146). */
    val doctor: DoctorToCall? = null,
) {
    /**
     * Whether the board shows the critical values. Never a sensitive test's (ADR-079): staff allowed
     * to see them open the test, where the permission is checked and the opening is audited.
     */
    val valuesShown: Boolean get() = !test.version.sensitive
}

/** A referring doctor, with the mobile number the lab has for them, if any. */
internal data class DoctorToCall(
    val fullName: String,
    val mobile: String?,
) {
    override fun toString(): String = "DoctorToCall"
}

/** Which alerts the board shows: those open, or those closed in the last week. */
internal enum class AlertList {
    OPEN,
    CLOSED,
}

/**
 * The critical-calls board, the call log and the lab's call time (REQ-RSLT-009, REQ-RSLT-010,
 * ADR-068). Staff see the alerts of tests at their sites.
 */
@Service
internal class CriticalCalls(
    private val entitlements: Entitlements,
    private val policy: Policy,
    private val sites: Sites,
    private val alerts: CriticalAlertRepository,
    private val results: TestResultRepository,
    private val findResults: FindResults,
    private val practitioners: Practitioners,
    private val auditLog: AuditLog,
    private val events: ApplicationEventPublisher,
    private val clock: Clock,
) {
    /** The alerts in [list] at the staff member's sites: open ones soonest due first, closed ones latest first. */
    @Transactional(readOnly = true)
    fun board(list: AlertList): List<AlertRecord> {
        policy.require(ResultsPermissions.VIEW, Purpose.CARE)
        val seen = sites.all().map { it.id }.filter { policy.allows(ResultsPermissions.VIEW, it) }
        if (seen.isEmpty()) return emptyList()
        val found =
            when (list) {
                AlertList.OPEN -> alerts.open(seen)
                AlertList.CLOSED -> alerts.closedSince(seen, clock.instant().minus(CLOSED_SHOWN), MAX_CLOSED)
            }
        return withTests(found)
    }

    /** Staff log a call about alert [id]; one that reaches someone closes it (REQ-RSLT-010). */
    @Transactional
    fun log(
        id: CriticalAlertId,
        form: CallForm,
    ): AlertRecord {
        entitlements.require(ResultsFeatures.RESULTS)
        policy.require(ResultsPermissions.LOG_CRITICAL_CALL, Purpose.CARE)
        val alert = alerts.lockAndFind(id) ?: throw ResourceNotFound("critical-alert")
        val test = results.find(alert.testResultId)
        if (test == null || !policy.allows(ResultsPermissions.LOG_CRITICAL_CALL, test.siteId)) throw ResourceNotFound("critical-alert")
        if (!alert.open) throw AlertClosed()
        val details = CallDetails.of(form)
        val call =
            CriticalCall(
                id = Ids.new(),
                calledAt = clock.nowMicros(),
                calledBy = checkNotNull(ActorContext.current().userId) { "Staff log calls" },
                person = details.person,
                relation = details.relation,
                phone = details.phone,
                reached = details.reached,
                readBack = details.readBack,
                note = details.note,
            )
        alerts.insertCall(alert.id, call)
        if (call.reached) alerts.close(alert.id, call.calledAt, AlertClosure.CALLED)
        auditLog.record(
            AuditEntry(
                "results.critical-call.logged",
                CriticalAlertTracker.ENTITY,
                alert.id.value,
                Purpose.CARE,
                detail = mapOf("call" to call.id, "relation" to call.relation, "reached" to call.reached),
            ),
        )
        events.publishEvent(
            CriticalCallLogged(
                Ids.new(),
                TenantContext.current(),
                call.calledAt,
                alert.id.value,
                call.id,
                alert.testResultId,
                call.reached,
            ),
        )
        return withTests(listOf(checkNotNull(alerts.find(alert.id)))).single()
    }

    /** The lab's call time. */
    @Transactional(readOnly = true)
    fun policy(): CriticalPolicy {
        policy.require(ResultsPermissions.VIEW, Purpose.CARE)
        return alerts.policy()
    }

    /**
     * The lab admin sets the call time, for alerts opened from now on, the [escalation] contact, if any
     * (ADR-088), and the [second], for when the first one's message fails (ADR-146).
     */
    @Transactional
    fun setPolicy(
        minutes: Int,
        escalation: ContactForm? = null,
        second: ContactForm? = null,
    ): CriticalPolicy {
        entitlements.require(ResultsFeatures.RESULTS)
        policy.require(ResultsPermissions.MANAGE_CRITICAL_POLICY, Purpose.CARE)
        val updated = CriticalPolicy.of(minutes, escalation, second)
        val before = alerts.policy()
        if (updated == before) return before
        alerts.savePolicy(updated, clock.nowMicros(), checkNotNull(ActorContext.current().userId) { "The lab admin sets it" })
        auditLog.record(
            AuditEntry(
                "results.critical-policy.changed",
                "results.critical-policy",
                TenantContext.current().value,
                Purpose.CARE,
                detail =
                    mapOf(
                        "from" to before.callWithinMinutes,
                        "to" to updated.callWithinMinutes,
                        "escalationChanged" to (before.escalation != updated.escalation),
                        "escalation" to (updated.escalation != null),
                        "secondEscalationChanged" to (before.secondEscalation != updated.secondEscalation),
                        "secondEscalation" to (updated.secondEscalation != null),
                    ),
            ),
        )
        return updated
    }

    private fun withTests(found: List<CriticalAlert>): List<AlertRecord> {
        val tests = findResults.records(results.findAll(found.map { it.testResultId }).values.toList()).associateBy { it.test.id }
        val now = clock.instant()
        return found.map { alert ->
            val test = checkNotNull(tests[alert.testResultId]) { "An alert's test result is the lab's" }
            // Only an open alert's doctor is still to be phoned.
            val doctor =
                test.visit.referringDoctor
                    ?.takeIf { alert.open }
                    ?.let { DoctorToCall(it.fullName, practitioners.mobile(it.id)) }
            AlertRecord(alert, alert.status(now), test, alert.corrects?.let(alerts::find), doctor)
        }
    }

    private companion object {
        val CLOSED_SHOWN: Duration = Duration.ofDays(7)
        const val MAX_CLOSED = 200
    }
}

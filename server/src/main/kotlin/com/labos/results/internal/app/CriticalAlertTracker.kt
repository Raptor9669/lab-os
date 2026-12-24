package com.labos.results.internal.app

import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.Ids
import com.labos.platform.Purpose
import com.labos.platform.TenantContext
import com.labos.results.events.CriticalValueDetected
import com.labos.results.internal.db.CriticalAlertRepository
import com.labos.results.internal.domain.AlertClosure
import com.labos.results.internal.domain.CriticalAlert
import com.labos.results.internal.domain.CriticalAlertId
import com.labos.results.internal.domain.RecordedValue
import com.labos.results.internal.domain.Revision
import com.labos.results.internal.domain.TestResult
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Component
import java.time.Instant

/**
 * Opens and closes a test's critical alert as its values are recorded (REQ-RSLT-009, ADR-068), in the
 * transaction that records them: a critical value opens one unless the test has one open, and the
 * open one closes as replaced once no current value of the test is critical. When someone was
 * already told of a critical value, the value that leaves the test with none opens an alert for a
 * call back instead, which closes only with a call (ADR-105). Values recorded together, as one and
 * those calculated from it, are judged together, once all of them are known. Opening one schedules its escalation
 * at its due time (ADR-088).
 */
@Component
internal class CriticalAlertTracker(
    private val alerts: CriticalAlertRepository,
    private val escalations: CriticalAlertEscalations,
    private val auditLog: AuditLog,
    private val events: ApplicationEventPublisher,
) {
    /** [values] have just become the values of their parameters in [test], as it was before them. */
    fun recorded(
        test: TestResult,
        values: List<RecordedValue>,
    ) {
        val first = values.firstOrNull() ?: return
        val open = alerts.lockOpen(test.id)
        val critical = values.firstOrNull { it.revision.critical }
        val replaced = values.map { it.parameter.id }.toSet()
        val othersCritical = test.parameters.any { it.id !in replaced && it.current?.critical == true }
        // An open alert stands while a value is critical, and a call back until someone is reached.
        val stands = critical != null || othersCritical || open?.corrects != null
        when {
            critical != null && open == null -> open(test, critical)
            stands -> Unit
            open != null -> replaced(open, first.revision)
            else -> alerts.latest(test.id)?.takeIf { it.owesCallBack }?.let { open(test, first, corrects = it.id) }
        }
    }

    /**
     * [values], every value [test] had, were withdrawn [at] as another sample's (ADR-144): its open
     * alert closes, and whoever was told of a critical one is owed a call back.
     */
    fun withdrawn(
        test: TestResult,
        values: List<RecordedValue>,
        at: Instant,
    ) {
        val told = values.firstOrNull { it.revision.critical } ?: values.firstOrNull() ?: return
        val value = told.copy(revision = told.revision.copy(recordedAt = at))
        val open = alerts.lockOpen(test.id)
        when {
            open?.corrects != null -> Unit
            open != null -> replaced(open, value.revision)
            else -> alerts.latest(test.id)?.takeIf { it.owesCallBack }?.let { open(test, value, corrects = it.id) }
        }
    }

    /**
     * Opens an alert on [value]: for its critical value, or, when it [corrects] an alert someone
     * was reached about, for the call back the lab owes them. Only a critical value is announced.
     */
    private fun open(
        test: TestResult,
        value: RecordedValue,
        corrects: CriticalAlertId? = null,
    ) {
        val (parameter, revision) = value
        val alert =
            CriticalAlert(
                id = CriticalAlertId(Ids.new()),
                testResultId = test.id,
                resultId = parameter.id,
                revision = revision.number,
                openedAt = revision.recordedAt,
                dueAt = alerts.policy().dueFrom(revision.recordedAt),
                closedAt = null,
                closedAs = null,
                calls = emptyList(),
                corrects = corrects,
            )
        alerts.insert(alert)
        escalations.schedule(alert)
        val detail = mapOf("testResult" to test.id.value, "result" to parameter.id, "revision" to revision.number)
        if (corrects != null) {
            val action = "results.critical-alert.call-back-opened"
            auditLog.record(AuditEntry(action, ENTITY, alert.id.value, Purpose.CARE, detail = detail + ("corrects" to corrects.value)))
            return
        }
        auditLog.record(AuditEntry("results.critical-alert.opened", ENTITY, alert.id.value, Purpose.CARE, detail = detail))
        events.publishEvent(
            CriticalValueDetected(
                Ids.new(),
                TenantContext.current(),
                alert.openedAt,
                alert.id.value,
                test.id,
                test.orderItemId,
                test.visitId,
                parameter.code,
                alert.dueAt,
            ),
        )
    }

    private fun replaced(
        alert: CriticalAlert,
        revision: Revision,
    ) {
        alerts.close(alert.id, revision.recordedAt, AlertClosure.REPLACED)
        auditLog.record(
            AuditEntry(
                "results.critical-alert.replaced",
                ENTITY,
                alert.id.value,
                Purpose.CARE,
                detail = mapOf("testResult" to alert.testResultId.value, "revision" to revision.number),
            ),
        )
    }

    companion object {
        const val ENTITY = "results.critical-alert"
    }
}

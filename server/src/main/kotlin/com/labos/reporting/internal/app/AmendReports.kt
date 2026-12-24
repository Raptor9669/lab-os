package com.labos.reporting.internal.app

import com.labos.orders.OrderItems
import com.labos.orders.Visits
import com.labos.platform.ActorContext
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.Entitlements
import com.labos.platform.FieldError
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import com.labos.platform.nowMicros
import com.labos.reporting.ReportId
import com.labos.reporting.internal.ReportingFeatures
import com.labos.reporting.internal.ReportingPermissions
import com.labos.reporting.internal.db.ReportRepository
import com.labos.reporting.internal.db.ReportVersionRepository
import com.labos.reporting.internal.domain.Amendment
import com.labos.reporting.internal.domain.InvalidAmendment
import com.labos.reporting.internal.domain.ReportNotAmendable
import com.labos.reporting.internal.domain.ReportProgress
import com.labos.reporting.internal.domain.ReportStatus
import com.labos.reporting.internal.domain.ReportVersionStatus
import com.labos.results.ResultReopening
import com.labos.results.TestResultId
import com.labos.results.TestResults
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/**
 * Amending a signed report (plan §3.5, implementation guide §10.6, ADR-073). A signatory reopens it
 * with a reason, naming the tests whose values were wrong, which go back to the bench; none, when
 * only the visit's details were; or withdrawing those that should never have been reported (ADR-141).
 * The report then follows its results again, and the version a signatory signs next replaces the
 * signed one, which stays, superseded, as it was signed.
 */
@Service
internal class AmendReports(
    private val entitlements: Entitlements,
    private val policy: Policy,
    private val reports: ReportRepository,
    private val versions: ReportVersionRepository,
    private val visits: Visits,
    private val testResults: TestResults,
    private val reopening: ResultReopening,
    private val orderItems: OrderItems,
    private val auditLog: AuditLog,
    private val clock: Clock,
) {
    /** Reopens signed [id] for [reason], sending [tests] back to the bench and taking [withdrawn] off the report for good. */
    @Transactional
    fun start(
        id: ReportId,
        reason: String,
        tests: List<TestResultId>,
        withdrawn: List<TestResultId> = emptyList(),
    ) {
        entitlements.require(ReportingFeatures.REPORTS)
        policy.require(ReportingPermissions.AMEND, Purpose.CARE)
        val report =
            reports.lock(id)?.takeIf { policy.allows(ReportingPermissions.AMEND, it.siteId) } ?: throw ResourceNotFound("report")
        // A report following an interim is amended too: its next version replaces the interim (ADR-076).
        if (report.status != ReportStatus.AUTHORISED && report.interimVersion == null) throw ReportNotAmendable()
        val validated = testResults.ofVisit(report.visitId).filter { it.validated }.associate { it.id to it.orderItemId }
        val cleaned = reason.trim()
        check(cleaned, tests, withdrawn, validated.keys)

        reopening.reopen(tests, cleaned)
        if (withdrawn.isNotEmpty()) orderItems.withdraw(report.visitId, withdrawn.map(validated::getValue), cleaned)
        val visit = checkNotNull(visits.find(report.visitId)) { "A report's visit is the lab's" }
        val signed = versions.ofReport(id).last { it.status == ReportVersionStatus.AUTHORISED }
        val now = clock.nowMicros()
        val amendment = Amendment(signed.number, cleaned, now, checkNotNull(ActorContext.current().userId) { "Staff amend reports" })
        val progress = ReportProgress.of(visit, testResults.ofVisit(report.visitId))
        val readyAt = if (progress.status == ReportStatus.READY) report.readyAt ?: now else null
        reports.startAmendment(id, amendment, progress, readyAt, report.version)
        auditLog.record(
            AuditEntry(
                "reporting.report.amendment-started",
                TrackReports.ENTITY,
                id.value,
                Purpose.CARE,
                // The reason stays with the report, and then its next version: the trail holds IDs, never what was wrong.
                mapOf("replaces" to signed.id.value, "reopened" to tests.size, "withdrawn" to withdrawn.size),
            ),
        )
    }

    private fun check(
        reason: String,
        tests: List<TestResultId>,
        withdrawn: List<TestResultId>,
        validated: Set<TestResultId>,
    ) {
        val errors =
            buildList {
                when {
                    reason.isEmpty() -> add(FieldError("reason", "Required"))
                    reason.length > Amendment.MAX_REASON -> add(FieldError("reason", "Size"))
                }
                if (tests.toSet().size != tests.size) add(FieldError("testResultIds", "Duplicate"))
                if (!validated.containsAll(tests)) add(FieldError("testResultIds", "NotOnReport"))
                when {
                    withdrawn.toSet().size != withdrawn.size || withdrawn.any(tests::contains) -> add(FieldError(WITHDRAWN, "Duplicate"))

                    !validated.containsAll(withdrawn) -> add(FieldError(WITHDRAWN, "NotOnReport"))

                    // With nothing left to report, the report is voided instead.
                    withdrawn.isNotEmpty() && withdrawn.size == validated.size -> add(FieldError(WITHDRAWN, "EveryTest"))
                }
            }
        if (errors.isNotEmpty()) throw InvalidAmendment(errors)
    }

    private companion object {
        const val WITHDRAWN = "withdrawnTestResultIds"
    }
}

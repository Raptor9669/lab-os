package com.labos.reporting.internal.app

import com.labos.orders.OrderItems
import com.labos.orders.VisitMoveCheck
import com.labos.orders.VisitSummary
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
import com.labos.reporting.internal.domain.InvalidVoid
import com.labos.reporting.internal.domain.ReportNotVoidable
import com.labos.reporting.internal.domain.ReportProgress
import com.labos.reporting.internal.domain.ReportStatus
import com.labos.reporting.internal.domain.ReportVersionStatus
import com.labos.reporting.internal.domain.VersionVoiding
import com.labos.reporting.internal.domain.VisitReportSigned
import com.labos.results.TestResults
import org.springframework.stereotype.Component
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/**
 * Voids a signed report that should never have been (REQ-REPT-038, ADR-141), such as one signed for
 * the wrong patient: a signatory says why. Every version of it is voided and stays kept as it was
 * signed; its links open nothing, its verification page says it is void, and the report waits to be
 * signed afresh. What was wrong is then put right, by moving the visit or sending tests back.
 */
@Service
internal class VoidReports(
    private val entitlements: Entitlements,
    private val policy: Policy,
    private val reports: ReportRepository,
    private val versions: ReportVersionRepository,
    private val links: WithdrawReportLink,
    private val handovers: Handovers,
    private val coSignings: CoSignings,
    private val visits: Visits,
    private val testResults: TestResults,
    private val orderItems: OrderItems,
    private val auditLog: AuditLog,
    private val clock: Clock,
) {
    @Transactional
    fun void(
        id: ReportId,
        reason: String,
    ) {
        entitlements.require(ReportingFeatures.REPORTS)
        policy.require(ReportingPermissions.AMEND, Purpose.CARE)
        val report =
            reports.lock(id)?.takeIf { policy.allows(ReportingPermissions.AMEND, it.siteId) } ?: throw ResourceNotFound("report")
        if (!report.signed && report.amendment == null) throw ReportNotVoidable()
        val voiding =
            VersionVoiding(checked(reason), clock.nowMicros(), checkNotNull(ActorContext.current().userId) { "Staff void reports" })
        val standing = versions.ofReport(id).last { it.status == ReportVersionStatus.AUTHORISED }

        val visit = checkNotNull(visits.find(report.visitId)) { "A report's visit is the lab's" }
        handovers.voiding(report, standing, visit.patientId)
        versions.void(id, voiding)
        links.reportVoided(id, voiding.by)
        coSignings.discard(id, voiding.at)
        orderItems.unsigned(report.visitId)
        val progress = ReportProgress.of(visit, testResults.ofVisit(report.visitId))
        val readyAt = if (progress.status == ReportStatus.READY) report.readyAt ?: voiding.at else null
        reports.void(id, progress, readyAt, voiding.at, report.version)
        auditLog.record(
            AuditEntry(
                "reporting.report.voided",
                TrackReports.ENTITY,
                id.value,
                Purpose.CARE,
                // The reason stays with the versions: the trail holds IDs, never what was wrong.
                mapOf("version" to standing.id.value),
            ),
        )
    }

    private fun checked(reason: String): String {
        val cleaned = reason.trim()
        val problem =
            when {
                cleaned.isEmpty() -> "Required"
                cleaned.length > Amendment.MAX_REASON -> "Size"
                else -> return cleaned
            }
        throw InvalidVoid(listOf(FieldError("reason", problem)))
    }
}

/**
 * Keeps a visit with a signed report on the patient the report names: it is voided first (ADR-141). A
 * report not signed yet moves with its visit, and a signing under way for it stops.
 */
@Component
internal class SignedReportsStay(
    private val reports: ReportRepository,
    private val coSignings: CoSignings,
    private val clock: Clock,
) : VisitMoveCheck {
    override fun check(visit: VisitSummary) {
        val report = reports.lockByVisit(visit.id) ?: return
        if (report.signed || report.amendment != null) throw VisitReportSigned()
        coSignings.discard(report.id, clock.nowMicros())
        reports.visitMoved(report.id, report.version)
    }
}

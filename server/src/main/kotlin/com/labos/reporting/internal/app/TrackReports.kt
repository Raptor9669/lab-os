package com.labos.reporting.internal.app

import com.labos.orders.VisitId
import com.labos.orders.Visits
import com.labos.orders.events.OrderItemsAdded
import com.labos.orders.events.OrderItemsCancelled
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.Ids
import com.labos.platform.Purpose
import com.labos.platform.TenantEventListener
import com.labos.platform.nowMicros
import com.labos.reporting.ReportId
import com.labos.reporting.internal.db.ReportRepository
import com.labos.reporting.internal.domain.Report
import com.labos.reporting.internal.domain.ReportProgress
import com.labos.reporting.internal.domain.ReportStatus
import com.labos.results.TestResults
import com.labos.results.events.ResultValidated
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/**
 * Keeps each visit's report in step with its tests, as the system (REQ-REPT-002): a draft from the
 * first test validated, ready once every test of the visit still to be done is. Each validation
 * or cancellation (ADR-100) is announced once and may be heard again, or out of order, so the
 * report's progress is counted afresh each time, under the report's lock.
 */
@Service
internal class TrackReports(
    private val visits: Visits,
    private val testResults: TestResults,
    private val reports: ReportRepository,
    private val coSignings: CoSignings,
    private val auditLog: AuditLog,
    private val clock: Clock,
) {
    /**
     * Counts [visitId]'s report again after tests of the visit were cancelled (ADR-100), when a report
     * waiting only on them is now ready and one with no test left is cancelled, or added (ADR-112),
     * when a ready one waits for them. A visit with no report yet gets none from either.
     */
    @Transactional
    fun testsChanged(visitId: VisitId) {
        if (reports.findByVisit(visitId) != null) validated(visitId)
    }

    @Transactional
    fun validated(visitId: VisitId) {
        val visit = visits.find(visitId) ?: return log.warn("Visit {} isn't the lab's", visitId)
        if (visit.items.isEmpty()) return cancel(visitId)
        val now = clock.nowMicros()
        val started = reports.insertIfAbsent(ReportId(Ids.new()), visit.id, visit.siteId, visit.items.size, visit.urgent, now)
        val report = checkNotNull(reports.lockByVisit(visitId)) { "A visit's report exists once started" }
        if (started) audit("reporting.report.drafted", report)
        // A signed report changes only by an amendment, which is a new version (guide §22.17).
        if (report.status ==
            ReportStatus.AUTHORISED
        ) {
            return log.warn("Report {} is signed: a result validated after it waits for an amendment", report.id)
        }

        val progress = ReportProgress.of(visit, testResults.ofVisit(visitId))
        if (progress == report.progress && report.status != ReportStatus.CANCELLED) return
        val ready = progress.status == ReportStatus.READY
        reports.update(report.id, progress, if (ready) report.readyAt ?: now else null, now, report.version)
        // Signatures given for the report as it was no longer say what it says (ADR-106).
        coSignings.discard(report.id, now)
        if (ready && report.status != ReportStatus.READY) audit("reporting.report.ready", report)
    }

    /** Cancels [visitId]'s report, if it has one: with every test cancelled it has nothing to report (ADR-100). */
    private fun cancel(visitId: VisitId) {
        val report = reports.lockByVisit(visitId)?.takeIf { it.status == ReportStatus.DRAFT || it.status == ReportStatus.READY } ?: return
        // A test a signed version carries is never cancelled, so nothing signed is left behind.
        check(!report.signed && report.amendment == null) { "Report ${report.id} has a signed version, and no test" }
        val now = clock.nowMicros()
        reports.cancel(report.id, now, report.version)
        coSignings.discard(report.id, now)
        audit("reporting.report.cancelled", report)
    }

    private fun audit(
        action: String,
        report: Report,
    ) {
        auditLog.record(AuditEntry(action, ENTITY, report.id.value, Purpose.CARE, detail = mapOf("visit" to report.visitId.value)))
    }

    companion object {
        const val ENTITY = "reporting.report"
        private val log = LoggerFactory.getLogger(TrackReports::class.java)
    }
}

/** Hears of validated results from results, and of cancelled and added tests from orders. */
@Component
internal class ReportingListener(
    private val track: TrackReports,
) {
    @TenantEventListener
    fun on(event: ResultValidated) = track.validated(event.visitId)

    @TenantEventListener
    fun on(event: OrderItemsCancelled) = track.testsChanged(event.visitId)

    @TenantEventListener
    fun on(event: OrderItemsAdded) = track.testsChanged(event.visitId)
}

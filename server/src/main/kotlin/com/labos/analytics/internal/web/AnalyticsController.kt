package com.labos.analytics.internal.web

import com.labos.analytics.internal.AnalyticsPermissions
import com.labos.analytics.internal.app.FindMis
import com.labos.analytics.internal.app.FindTatBoard
import com.labos.analytics.internal.domain.TatRules
import com.labos.analytics.internal.web.api.MisApi
import com.labos.analytics.internal.web.api.TatApi
import com.labos.analytics.internal.web.api.model.AnalyticsSite
import com.labos.analytics.internal.web.api.model.AnalyticsTest
import com.labos.analytics.internal.web.api.model.Collection
import com.labos.analytics.internal.web.api.model.CriticalCalls
import com.labos.analytics.internal.web.api.model.DailyRegistrations
import com.labos.analytics.internal.web.api.model.Mis
import com.labos.analytics.internal.web.api.model.PatientTurnaround
import com.labos.analytics.internal.web.api.model.PaymentMethod
import com.labos.analytics.internal.web.api.model.PendingReports
import com.labos.analytics.internal.web.api.model.Priority
import com.labos.analytics.internal.web.api.model.QcViolations
import com.labos.analytics.internal.web.api.model.Rejections
import com.labos.analytics.internal.web.api.model.TatBoard
import com.labos.analytics.internal.web.api.model.TatBoardItem
import com.labos.analytics.internal.web.api.model.TestTurnaround
import com.labos.platform.Purpose
import com.labos.platform.Requires
import com.labos.platform.SiteId
import com.labos.platform.atUtc
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.RestController
import java.time.LocalDate
import java.util.UUID
import com.labos.analytics.internal.domain.Mis as MisFigures
import com.labos.analytics.internal.domain.Priority as VisitPriority
import com.labos.analytics.internal.domain.TatBoard as Board
import com.labos.analytics.internal.web.api.model.TatStage as TatStageView

/** The TAT board and basic MIS (contract: contracts/openapi/analytics/analytics.yaml, ADR-086). */
@RestController
internal class AnalyticsController(
    private val board: FindTatBoard,
    private val mis: FindMis,
) : TatApi,
    MisApi {
    @Requires(AnalyticsPermissions.VIEW_TAT, Purpose.CARE)
    override fun getTatBoard(siteId: UUID): ResponseEntity<TatBoard> = ResponseEntity.ok(board.of(SiteId(siteId)).toView())

    @Requires(AnalyticsPermissions.VIEW_MIS, Purpose.QUALITY)
    override fun getMis(
        siteId: UUID,
        from: LocalDate,
        until: LocalDate,
    ): ResponseEntity<Mis> = ResponseEntity.ok(mis.of(SiteId(siteId), from, until).toView())
}

private fun Board.toView(): TatBoard =
    TatBoard(
        site = AnalyticsSite(siteId.value, siteName),
        at = at.atUtc(),
        total = total,
        breached = breached,
        items =
            items.map {
                TatBoardItem(
                    testResultId = it.testResultId,
                    sampleId = it.sampleId,
                    visitNumber = it.visitNumber,
                    test = AnalyticsTest(it.testCode, it.testName),
                    priority = it.priority.toView(),
                    stage = TatStageView.forValue(it.stage.code),
                    receivedAt = it.receivedAt.atUtc(),
                    dueAt = it.dueAt.atUtc(),
                    minutesLeft = TatRules.minutesLeft(it.dueAt, at),
                )
            },
    )

private fun MisFigures.toView(): Mis =
    Mis(
        site = AnalyticsSite(siteId.value, siteName),
        from = period.from,
        until = period.until,
        registrations = registrations.map { DailyRegistrations(it.day, it.routine, it.urgent) },
        collections = collections.map { Collection(PaymentMethod.forValue(it.method), it.takenPaise, it.refundedPaise) },
        pendingReports = PendingReports(pendingReports.awaitingResults, pendingReports.awaitingSignature, pendingReports.beingAmended),
        turnaround =
            turnaround.map {
                TestTurnaround(
                    test = AnalyticsTest(it.testCode, it.testName),
                    priority = it.priority.toView(),
                    authorised = it.authorised,
                    withinTarget = it.withinTarget,
                    medianLabMinutes = it.medianLabMinutes,
                    p90LabMinutes = it.p90LabMinutes,
                    medianTransportMinutes = it.medianTransportMinutes,
                )
            },
        patientTurnaround =
            patientTurnaround.map {
                PatientTurnaround(it.priority.toView(), it.registered, it.delivered, it.medianMinutes)
            },
        rejections = rejections.map { Rejections(it.reason, it.count) },
        criticalCalls =
            CriticalCalls(
                criticalCalls.opened,
                criticalCalls.calledInTime,
                criticalCalls.calledLate,
                criticalCalls.openPastDue,
            ),
        qcViolations = QcViolations(qcViolations.raised, qcViolations.resolved),
    )

private fun VisitPriority.toView(): Priority = Priority.forValue(code)

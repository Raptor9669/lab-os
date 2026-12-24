package com.labos.quality.internal.web

import com.labos.catalog.TestId
import com.labos.instruments.AnalyzerId
import com.labos.platform.ETags
import com.labos.platform.Idempotency
import com.labos.platform.IdempotentResponse
import com.labos.platform.Purpose
import com.labos.platform.Requires
import com.labos.platform.execute
import com.labos.quality.QcSubject
import com.labos.quality.internal.QualityPermissions
import com.labos.quality.internal.app.FindQc
import com.labos.quality.internal.app.FindResultsAtRisk
import com.labos.quality.internal.app.RecordQcRuns
import com.labos.quality.internal.app.ResolveQcViolations
import com.labos.quality.internal.app.RunForm
import com.labos.quality.internal.app.ValueForm
import com.labos.quality.internal.web.api.QcRunsApi
import com.labos.quality.internal.web.api.model.LeveyJennings
import com.labos.quality.internal.web.api.model.NewQcRun
import com.labos.quality.internal.web.api.model.QcCorrectiveAction
import com.labos.quality.internal.web.api.model.QcResolution
import com.labos.quality.internal.web.api.model.QcResultsAtRisk
import com.labos.quality.internal.web.api.model.QcRun
import com.labos.quality.internal.web.api.model.QcRunList
import com.labos.quality.internal.web.api.model.QcViolation
import com.labos.quality.internal.web.api.model.QcViolationFilter
import com.labos.quality.internal.web.api.model.QcViolationList
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.RestController
import java.time.LocalDate
import java.util.UUID

/** QC runs, their violations and the Levey-Jennings charts (contract: quality.yaml, ADR-083). A violation's ETag is its version. */
@RestController
internal class QcRunsController(
    private val findQc: FindQc,
    private val recordQcRuns: RecordQcRuns,
    private val resolveQcViolations: ResolveQcViolations,
    private val findResultsAtRisk: FindResultsAtRisk,
    private val idempotency: Idempotency,
) : QcRunsApi {
    @Requires(QualityPermissions.VIEW, Purpose.QUALITY)
    override fun listQcRuns(
        analyzerId: UUID,
        testId: UUID,
    ): ResponseEntity<QcRunList> {
        val runs = findQc.runs(QcSubject(AnalyzerId(analyzerId), TestId(testId)))
        return ResponseEntity.ok(QcRunList(runs.items.map { it.toView(runs.names) }))
    }

    @Requires(QualityPermissions.RECORD, Purpose.QUALITY)
    override fun recordQcRun(
        idempotencyKey: UUID,
        newQcRun: NewQcRun,
    ): ResponseEntity<QcRun> =
        idempotency
            .execute(idempotencyKey, RECORD_RUN, newQcRun) {
                val form =
                    RunForm(
                        analyzerId = AnalyzerId(newQcRun.analyzerId),
                        testId = TestId(newQcRun.testId),
                        runAt = newQcRun.runAt.toInstant(),
                        values = newQcRun.readings.map { ValueForm(it.materialId, it.parameterCode, it.value) },
                    )
                val run = findQc.run(recordQcRuns.record(form).run.id)
                IdempotentResponse.created(run.items.toView(run.names))
            }.toResponseEntity()

    @Requires(QualityPermissions.VIEW, Purpose.QUALITY)
    override fun listQcViolations(status: QcViolationFilter?): ResponseEntity<QcViolationList> {
        val violations = findQc.violations(open = status != QcViolationFilter.RESOLVED)
        return ResponseEntity.ok(QcViolationList(violations.items.items.map { it.toView(violations.names) }, violations.items.more))
    }

    @Requires(QualityPermissions.RESOLVE, Purpose.QUALITY)
    override fun resolveQcViolation(
        violationId: UUID,
        ifMatch: String,
        qcResolution: QcResolution,
    ): ResponseEntity<QcViolation> {
        val version = ETags.expectedVersion(ifMatch)
        val resolved = resolveQcViolations.resolve(violationId, version, qcResolution.correctiveAction, qcResolution.resultsReview)
        return viewOf(resolved.id)
    }

    @Requires(QualityPermissions.RESOLVE, Purpose.QUALITY)
    override fun recordQcCorrectiveAction(
        violationId: UUID,
        ifMatch: String,
        qcCorrectiveAction: QcCorrectiveAction,
    ): ResponseEntity<QcViolation> {
        val (text, countsAfresh) = qcCorrectiveAction
        return viewOf(resolveQcViolations.recordAction(violationId, ETags.expectedVersion(ifMatch), text, countsAfresh).id)
    }

    @Requires(QualityPermissions.VIEW, Purpose.QUALITY)
    override fun getQcResultsAtRisk(violationId: UUID): ResponseEntity<QcResultsAtRisk> =
        ResponseEntity.ok(findResultsAtRisk.of(violationId).toView())

    @Requires(QualityPermissions.VIEW, Purpose.QUALITY)
    override fun getLeveyJennings(
        analyzerId: UUID,
        testId: UUID,
        parameterCode: String,
        materialId: UUID,
        from: LocalDate?,
        to: LocalDate?,
    ): ResponseEntity<LeveyJennings> {
        val chart = findQc.leveyJennings(QcSubject(AnalyzerId(analyzerId), TestId(testId)), parameterCode, materialId, from, to)
        return ResponseEntity.ok(chart.items.toView(chart.names))
    }

    private fun viewOf(violationId: UUID): ResponseEntity<QcViolation> {
        val violation = findQc.violation(violationId)
        val version = violation.items.violation.version
        return ResponseEntity.ok().eTag(ETags.of(version)).body(violation.items.toView(violation.names))
    }

    private companion object {
        const val RECORD_RUN = "quality.qc-runs.create"
    }
}

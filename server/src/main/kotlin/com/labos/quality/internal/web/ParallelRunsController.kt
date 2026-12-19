package com.labos.quality.internal.web

import com.labos.platform.Idempotency
import com.labos.platform.IdempotentResponse
import com.labos.platform.Purpose
import com.labos.platform.Requires
import com.labos.platform.UserId
import com.labos.platform.atUtc
import com.labos.platform.execute
import com.labos.quality.internal.QualityPermissions
import com.labos.quality.internal.app.RunParallelRuns
import com.labos.quality.internal.domain.ParallelRun
import com.labos.quality.internal.domain.ParallelRunDifference
import com.labos.quality.internal.web.api.ParallelRunsApi
import com.labos.quality.internal.web.api.model.DifferenceExplanation
import com.labos.quality.internal.web.api.model.DifferenceKind
import com.labos.quality.internal.web.api.model.NewParallelRun
import com.labos.quality.internal.web.api.model.ParallelRunDetails
import com.labos.quality.internal.web.api.model.ParallelRunList
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.RestController
import java.util.UUID
import com.labos.quality.internal.web.api.model.ParallelRun as ParallelRunView
import com.labos.quality.internal.web.api.model.ParallelRunDifference as DifferenceView

/** The parallel run's comparisons and their explanations (contract: contracts/openapi/quality/quality.yaml, ADR-094). */
@RestController
internal class ParallelRunsController(
    private val parallelRuns: RunParallelRuns,
    private val idempotency: Idempotency,
) : ParallelRunsApi {
    @Requires(QualityPermissions.EXPLAIN_DIFFERENCES, Purpose.QUALITY)
    override fun listParallelRuns(): ResponseEntity<ParallelRunList> {
        val runs = parallelRuns.latest()
        return ResponseEntity.ok(ParallelRunList(runs.items.map { it.toView(runs.names) }))
    }

    @Requires(QualityPermissions.RUN_PARALLEL_RUNS, Purpose.QUALITY)
    override fun compareParallelRun(
        idempotencyKey: UUID,
        newParallelRun: NewParallelRun,
    ): ResponseEntity<ParallelRunView> =
        idempotency
            .execute(idempotencyKey, COMPARE, newParallelRun) {
                IdempotentResponse.created(parallelRuns.compare(newParallelRun.csv).toView(names = emptyMap()))
            }.toResponseEntity()

    @Requires(QualityPermissions.EXPLAIN_DIFFERENCES, Purpose.QUALITY)
    override fun getParallelRun(
        runId: UUID,
        unexplained: Boolean,
    ): ResponseEntity<ParallelRunDetails> {
        val details = parallelRuns.details(runId, unexplained)
        return ResponseEntity.ok(
            ParallelRunDetails(
                run = details.run.toView(details.names),
                differences = details.differences.map { it.toView(details.names) },
                more = details.more,
            ),
        )
    }

    @Requires(QualityPermissions.EXPLAIN_DIFFERENCES, Purpose.QUALITY)
    override fun explainDifference(
        runId: UUID,
        differenceId: UUID,
        differenceExplanation: DifferenceExplanation,
    ): ResponseEntity<DifferenceView> {
        val explained = parallelRuns.explain(runId, differenceId, differenceExplanation.explanation)
        return ResponseEntity.ok(explained.toView(names = emptyMap()))
    }

    private fun ParallelRun.toView(names: Map<UserId, String>): ParallelRunView =
        ParallelRunView(
            id = id,
            rows = rows,
            samples = samples,
            matched = matched,
            differences = differences,
            unexplained = unexplained,
            createdAt = createdAt.atUtc(),
            createdBy = names[createdBy],
        )

    private fun ParallelRunDifference.toView(names: Map<UserId, String>): DifferenceView =
        DifferenceView(
            id = id,
            sampleId = found.sampleId,
            testCode = found.testCode,
            parameterCode = found.parameterCode,
            kind = DifferenceKind.forValue(found.kind.code),
            earlier = found.earlier,
            labOs = found.labOs,
            explanation = explanation?.text,
            explainedAt = explanation?.at?.atUtc(),
            explainedBy = explanation?.by?.let(names::get),
        )

    private companion object {
        const val COMPARE = "quality.parallel-runs.create"
    }
}

package com.labos.results.internal.web

import com.labos.catalog.TestId
import com.labos.catalog.TestVersionId
import com.labos.platform.Idempotency
import com.labos.platform.IdempotentResponse
import com.labos.platform.Purpose
import com.labos.platform.Requires
import com.labos.platform.execute
import com.labos.results.TestResultId
import com.labos.results.internal.ResultsPermissions
import com.labos.results.internal.app.AffectedResult
import com.labos.results.internal.app.CorrectRanges
import com.labos.results.internal.domain.RangeChange
import com.labos.results.internal.web.api.RangeCorrectionsApi
import com.labos.results.internal.web.api.model.AffectedResultList
import com.labos.results.internal.web.api.model.CorrectedRanges
import com.labos.results.internal.web.api.model.Flag
import com.labos.results.internal.web.api.model.NewRangeCorrection
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.RestController
import java.util.UUID
import com.labos.results.internal.web.api.model.AffectedResult as AffectedResultView
import com.labos.results.internal.web.api.model.RangeChange as RangeChangeView

/** The results a corrected reference range changes (contract: contracts/openapi/results/results.yaml, ADR-145). */
@RestController
internal class RangeCorrectionController(
    private val correctRanges: CorrectRanges,
    private val idempotency: Idempotency,
) : RangeCorrectionsApi {
    @Requires(ResultsPermissions.CORRECT_RANGES, Purpose.CARE)
    override fun listAffectedResults(
        testId: UUID,
        days: Int,
    ): ResponseEntity<AffectedResultList> {
        val affected = correctRanges.affected(TestId(testId), days)
        return ResponseEntity.ok(
            AffectedResultList(
                versionId = affected.version.id.value,
                testCode = affected.version.testCode,
                testName = affected.version.name,
                items = affected.items.map { it.toView() },
                more = affected.more,
            ),
        )
    }

    @Requires(ResultsPermissions.CORRECT_RANGES, Purpose.CARE)
    override fun correctRanges(
        idempotencyKey: UUID,
        newRangeCorrection: NewRangeCorrection,
    ): ResponseEntity<CorrectedRanges> =
        idempotency
            .execute(idempotencyKey, CORRECT, newRangeCorrection) {
                val done =
                    correctRanges.approve(
                        TestId(newRangeCorrection.testId),
                        TestVersionId(newRangeCorrection.versionId),
                        newRangeCorrection.testResultIds.map(::TestResultId),
                        newRangeCorrection.reason,
                    )
                IdempotentResponse.created(CorrectedRanges(done.correction.id, done.reread, done.toSendBack))
            }.toResponseEntity()

    private companion object {
        const val CORRECT = "results.range-corrections.create"
    }
}

/** A sensitive test's values stay on its own screen, where each opening is audited (ADR-079). */
private fun AffectedResult.toView(): AffectedResultView =
    AffectedResultView(test = record.toSummary(), changes = changes.map { it.toView(shown = !record.version.sensitive) })

private fun RangeChange.toView(shown: Boolean): RangeChangeView =
    RangeChangeView(
        parameterCode = parameterCode,
        parameterName = parameterName,
        value = before?.reported?.takeIf { shown },
        unit = before?.unit?.takeIf { shown },
        flagBefore = before?.flag?.takeIf { shown }?.let { Flag.forValue(it.code) },
        flagAfter = after?.flag?.takeIf { shown }?.let { Flag.forValue(it.code) },
        rangeBefore = rangeBefore?.toView(decimals),
        rangeAfter = rangeAfter?.toView(decimals),
    )

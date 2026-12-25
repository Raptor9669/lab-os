package com.labos.results.internal.app

import com.labos.catalog.TestId
import com.labos.identity.PatientId
import com.labos.orders.VisitId
import com.labos.results.EarlierResult
import com.labos.results.ReportedValue
import com.labos.results.TestResults
import com.labos.results.ValueFlag
import com.labos.results.VisitTestResult
import com.labos.results.internal.db.HistoryRepository
import com.labos.results.internal.db.TestResultRepository
import com.labos.results.internal.domain.Flag
import com.labos.results.internal.domain.MigratedValue
import com.labos.results.internal.domain.TestResult
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Instant

/** Answers the modules that report results with a visit's test results and their current values. */
@Service
internal class VisitResults(
    private val results: TestResultRepository,
    private val history: HistoryRepository,
) : TestResults {
    @Transactional(readOnly = true)
    override fun ofVisit(visit: VisitId): List<VisitTestResult> =
        results.findByVisit(visit).filterNot { it.status.dropped }.map(::toVisitResult)

    @Transactional(readOnly = true)
    override fun earlier(
        patients: Set<PatientId>,
        test: TestId,
        before: Instant,
        limit: Int,
    ): List<EarlierResult> {
        require(limit > 0) { "At least one earlier result is asked for" }
        if (patients.isEmpty()) return emptyList()
        val validated =
            results.validatedBefore(patients, test, before, limit).map { result ->
                toVisitResult(result).let { EarlierResult(it.collectedAt, it.values, migrated = false) }
            }
        val migrated =
            history.earlier(patients, test, before, limit).map { sample ->
                EarlierResult(sample.maxOf { it.value.collectedAt }, sample.map { toReportedValue(it.value) }, migrated = true)
            }
        return (validated + migrated).sortedByDescending { it.collectedAt }.take(limit)
    }

    private fun toReportedValue(value: MigratedValue): ReportedValue =
        ReportedValue(
            parameterCode = value.parameterCode,
            reported = value.reported,
            unit = value.unit,
            flag = value.flag?.let(::toValueFlag),
            rangeLow = value.rangeLow,
            rangeHigh = value.rangeHigh,
        )

    private fun toVisitResult(test: TestResult): VisitTestResult =
        VisitTestResult(
            id = test.id,
            orderItemId = test.orderItemId,
            testVersionId = test.testVersionId,
            sampleId = test.sampleId,
            collectedAt = test.collectedAt,
            receivedAt = test.receivedAt,
            acceptedAt = test.acceptedAt,
            ageDays = test.patient.ageDays,
            validatedAt = test.validatedAt,
            validatedBy = test.validatedBy,
            patientCorrected = test.patientCorrected,
            rangesCorrected = test.rangesCorrected,
            sampleRemarks = test.sampleRemarks,
            values =
                test.parameters.mapNotNull { parameter ->
                    parameter.current?.let { revision ->
                        ReportedValue(
                            parameterCode = parameter.code,
                            reported = revision.evaluation.reported,
                            unit = revision.evaluation.unit,
                            flag = revision.evaluation.flag?.let(::toValueFlag),
                            rangeLow = revision.evaluation.range?.low,
                            rangeHigh = revision.evaluation.range?.high,
                        )
                    }
                },
        )

    private fun toValueFlag(flag: Flag): ValueFlag =
        when (flag) {
            Flag.NORMAL -> ValueFlag.NORMAL
            Flag.LOW -> ValueFlag.LOW
            Flag.HIGH -> ValueFlag.HIGH
            Flag.CRITICAL_LOW -> ValueFlag.CRITICAL_LOW
            Flag.CRITICAL_HIGH -> ValueFlag.CRITICAL_HIGH
            Flag.NO_RANGE -> ValueFlag.NO_RANGE
            Flag.NOT_NUMERIC -> ValueFlag.NOT_NUMERIC
            Flag.NOT_MEASURABLE -> ValueFlag.NOT_MEASURABLE
            Flag.UNIT_MISMATCH -> ValueFlag.UNIT_MISMATCH
            Flag.UNIT_MISSING -> ValueFlag.UNIT_MISSING
            Flag.ABNORMAL -> ValueFlag.ABNORMAL
            Flag.NOT_IN_LIST -> ValueFlag.NOT_IN_LIST
            Flag.IMPOSSIBLE -> ValueFlag.IMPOSSIBLE
        }
}

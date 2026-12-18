package com.labos.results.internal.app

import com.labos.catalog.TestId
import com.labos.identity.PatientId
import com.labos.orders.VisitId
import com.labos.results.ReportedValue
import com.labos.results.TestResults
import com.labos.results.ValueFlag
import com.labos.results.VisitTestResult
import com.labos.results.internal.db.TestResultRepository
import com.labos.results.internal.domain.Flag
import com.labos.results.internal.domain.TestResult
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Instant

/** Answers the modules that report results with a visit's test results and their current values. */
@Service
internal class VisitResults(
    private val results: TestResultRepository,
) : TestResults {
    @Transactional(readOnly = true)
    override fun ofVisit(visit: VisitId): List<VisitTestResult> = results.findByVisit(visit).map(::toVisitResult)

    @Transactional(readOnly = true)
    override fun earlier(
        patients: Set<PatientId>,
        test: TestId,
        before: Instant,
        limit: Int,
    ): List<VisitTestResult> {
        require(limit > 0) { "At least one earlier result is asked for" }
        return if (patients.isEmpty()) emptyList() else results.validatedBefore(patients, test, before, limit).map(::toVisitResult)
    }

    private fun toVisitResult(test: TestResult): VisitTestResult =
        VisitTestResult(
            id = test.id,
            orderItemId = test.orderItemId,
            testVersionId = test.testVersionId,
            sampleId = test.sampleId,
            collectedAt = test.collectedAt,
            receivedAt = test.receivedAt,
            acceptedAt = test.acceptedAt,
            ageDays = test.ageDays,
            validatedAt = test.validatedAt,
            validatedBy = test.validatedBy,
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
            Flag.UNIT_MISMATCH -> ValueFlag.UNIT_MISMATCH
            Flag.ABNORMAL -> ValueFlag.ABNORMAL
            Flag.NOT_IN_LIST -> ValueFlag.NOT_IN_LIST
        }
}

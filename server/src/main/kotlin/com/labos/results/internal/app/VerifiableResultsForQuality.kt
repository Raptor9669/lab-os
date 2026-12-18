package com.labos.results.internal.app

import com.labos.catalog.Tests
import com.labos.platform.SiteId
import com.labos.quality.VerifiableResults
import com.labos.quality.VerifiableTestResult
import com.labos.quality.VerifiableValue
import com.labos.results.internal.db.VerificationRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Instant

/** The test results LIS verification picks from, for `quality` (ADR-085). */
@Service
internal class VerifiableResultsForQuality(
    private val verification: VerificationRepository,
    private val tests: Tests,
) : VerifiableResults {
    @Transactional(readOnly = true)
    override fun pick(
        siteId: SiteId,
        from: Instant,
        until: Instant,
    ): List<VerifiableTestResult> {
        val picked = verification.pick(siteId, from, until)
        val versions = tests.versions(picked.map { it.testVersionId }.toSet())
        val shown = picked.filter { versions[it.testVersionId]?.sensitive == false }
        val values = verification.analyzerValues(shown.map { it.id }).groupBy { it.testResultId }
        return shown.mapNotNull { test ->
            val version = versions.getValue(test.testVersionId)
            val names = version.parameters.associate { it.code to it.name }
            val verifiable =
                values[test.id].orEmpty().mapNotNull { value ->
                    names[value.parameterCode]?.let { name ->
                        VerifiableValue(
                            parameterCode = value.parameterCode,
                            parameterName = name,
                            instrumentResultId = value.instrumentResultId,
                            analyzerId = value.analyzerId,
                            value = value.value,
                            reportedValue = value.reportedValue,
                            unit = value.unit,
                        )
                    }
                }
            verifiable.takeIf { it.isNotEmpty() }?.let {
                VerifiableTestResult(
                    id = test.id,
                    visitId = test.visitId,
                    sampleId = test.sampleId,
                    testId = test.testId,
                    testCode = version.testCode,
                    testName = version.name,
                    validatedAt = test.validatedAt,
                    values = it,
                )
            }
        }
    }
}

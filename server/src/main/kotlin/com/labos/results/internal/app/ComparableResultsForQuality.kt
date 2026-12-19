package com.labos.results.internal.app

import com.labos.catalog.Tests
import com.labos.quality.ComparableResults
import com.labos.quality.ComparableTest
import com.labos.quality.ComparableValue
import com.labos.results.internal.db.TestResultRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** The tests on samples as they are now, for `quality`'s parallel-run comparison (ADR-094). */
@Service
internal class ComparableResultsForQuality(
    private val results: TestResultRepository,
    private val tests: Tests,
) : ComparableResults {
    @Transactional(readOnly = true)
    override fun ofSamples(sampleIds: Collection<String>): List<ComparableTest> {
        val found = results.findBySamples(sampleIds.toSet())
        val versions = tests.versions(found.map { it.testVersionId }.toSet())
        return found.map { test ->
            val version = checkNotNull(versions[test.testVersionId]) { "A test result's version is the lab's" }
            ComparableTest(
                sampleId = test.sampleId,
                testCode = version.testCode,
                sensitive = version.sensitive,
                validated = test.validatedAt != null,
                values =
                    test.parameters.mapNotNull { parameter ->
                        parameter.current?.evaluation?.let { value ->
                            ComparableValue(
                                parameterCode = parameter.code,
                                reported = value.reported,
                                unit = value.unit,
                                flag = value.flag?.code,
                                rangeLow = value.range?.low,
                                rangeHigh = value.range?.high,
                            )
                        }
                    },
            )
        }
    }
}

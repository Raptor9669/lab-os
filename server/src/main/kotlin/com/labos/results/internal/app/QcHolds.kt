package com.labos.results.internal.app

import com.labos.catalog.TestVersionDetails
import com.labos.catalog.TestVersionId
import com.labos.quality.QcSubject
import com.labos.quality.Quality
import com.labos.results.TestResultId
import com.labos.results.internal.domain.TestResult
import org.springframework.stereotype.Component

/**
 * Which test results the QC gate holds (REQ-RSLT-015, ADR-083): those with a value from an analyzer
 * whose QC of the test has a violation open. A value entered by hand records no analyzer, so it is
 * never held.
 */
@Component
internal class QcHolds(
    private val quality: Quality,
) {
    /** Of [tests], whose versions are [versions], those QC holds. */
    fun of(
        tests: Collection<TestResult>,
        versions: Map<TestVersionId, TestVersionDetails>,
    ): Set<TestResultId> {
        val subjects =
            tests.associate { test ->
                val testId = test.testId ?: versions.getValue(test.testVersionId).testId
                test.id to test.parameters.mapNotNull { it.current?.analyzer?.analyzerId }.map { QcSubject(it, testId) }.toSet()
            }
        val all = subjects.values.flatten().toSet()
        if (all.isEmpty()) return emptySet()
        val held = quality.held(all)
        return subjects.filterValues { each -> each.any { it in held } }.keys
    }
}

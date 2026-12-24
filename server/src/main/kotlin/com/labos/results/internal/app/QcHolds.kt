package com.labos.results.internal.app

import com.labos.catalog.TestVersionDetails
import com.labos.catalog.TestVersionId
import com.labos.quality.QcMeasured
import com.labos.quality.QcStanding
import com.labos.quality.QcSubject
import com.labos.quality.Quality
import com.labos.results.TestResultId
import com.labos.results.internal.domain.TestResult
import org.springframework.stereotype.Component

/**
 * What QC says of test results (REQ-RSLT-015, ADR-083, ADR-145): of each with a value from an analyzer,
 * whether the QC of its test there has a violation open, or no run that passed in time. A value
 * entered by hand records no analyzer, so QC says nothing of it.
 */
@Component
internal class QcHolds(
    private val quality: Quality,
) {
    /** What QC says of each of [tests], whose versions are [versions]: the worst of its values'. */
    fun of(
        tests: Collection<TestResult>,
        versions: Map<TestVersionId, TestVersionDetails>,
    ): Map<TestResultId, QcStanding> {
        val measured =
            tests.associate { test ->
                val testId = test.testId ?: versions.getValue(test.testVersionId).testId
                test.id to
                    test.parameters
                        .mapNotNull { it.current }
                        .mapNotNull { value -> value.analyzer?.let { QcMeasured(QcSubject(it.analyzerId, testId), value.recordedAt) } }
            }
        val standing = quality.standing(measured.values.flatten().toSet())
        return measured.mapValues { (_, values) -> values.maxOfOrNull { standing.getValue(it) } ?: QcStanding.GOOD }
    }
}

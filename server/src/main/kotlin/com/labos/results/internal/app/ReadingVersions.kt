package com.labos.results.internal.app

import com.labos.catalog.TestVersionDetails
import com.labos.catalog.Tests
import com.labos.results.TestResultId
import com.labos.results.internal.domain.RangeCorrections
import com.labos.results.internal.domain.TestResult
import org.springframework.stereotype.Component

/**
 * The version of its test each result is read by: the one it was measured by, with the ranges of
 * the version a signatory approved in its place, if one was (ADR-145).
 */
@Component
internal class ReadingVersions(
    private val tests: Tests,
) {
    fun of(test: TestResult): TestVersionDetails = of(listOf(test)).getValue(test.id)

    /** The version of each of [found], read in one go. */
    fun of(found: Collection<TestResult>): Map<TestResultId, TestVersionDetails> {
        val versions = tests.versions(found.flatMap { listOfNotNull(it.testVersionId, it.rangesVersionId) }.toSet())
        return found.associate { test ->
            val measured = checkNotNull(versions[test.testVersionId]) { "A test result's version is the lab's" }
            val ranges = test.rangesVersionId?.let { checkNotNull(versions[it]) { "A corrected range's version is the lab's" } }
            test.id to (ranges?.let { RangeCorrections.withRangesOf(measured, it) } ?: measured)
        }
    }
}

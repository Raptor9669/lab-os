package com.labos.tools.validationreport

import com.labos.testkit.RequirementResult
import com.labos.testkit.RequirementResult.Status

/** How far a requirement is verified in this build. */
enum class Coverage(
    val label: String,
) {
    VERIFIED("Verified"),
    FAILING("Failing"),
    NOT_COVERED("No passing test"),
    MANUAL("Manual, recorded at release"),
}

/** One row of the traceability matrix: a requirement and the tests that name it. */
data class TracedRequirement(
    val requirement: Requirement,
    val tests: List<RequirementResult>,
) {
    val passed: Int get() = tests.count { it.status == Status.PASSED }
    val failed: Int get() = tests.count { it.status == Status.FAILED }

    val coverage: Coverage
        get() =
            when {
                failed > 0 -> Coverage.FAILING
                requirement.verify != Verification.AUTOMATED -> Coverage.MANUAL
                passed > 0 -> Coverage.VERIFIED
                else -> Coverage.NOT_COVERED
            }
}

/**
 * The registry joined with this build's test results (implementation guide §13.1, §13.5). Its
 * [problems] fail the build: a broken registry, a failing test, a test naming a requirement that
 * doesn't exist, and a high-risk requirement without a passing automated test. A manual or
 * inspection requirement needs a recorded run for the release instead, outside this build.
 */
class Traceability(
    private val registry: Registry,
    results: List<RequirementResult>,
) {
    private val known = registry.requirements.map { it.id }.toSet()

    val rows: List<TracedRequirement> =
        registry.requirements.map { requirement -> TracedRequirement(requirement, results.filter { it.requirement == requirement.id }) }

    /** Tests that name a requirement the registry doesn't have, by that requirement. */
    val unknown: Map<String, List<String>> =
        results
            .filter { it.requirement !in known }
            .groupBy({ it.requirement }, { it.test })
            .toSortedMap()

    val problems: List<String>
        get() =
            buildList {
                addAll(registry.problems)
                unknown.forEach { (id, tests) ->
                    add("$id is not in the registry, but ${tests.size} test(s) name it: ${tests.joinToString()}")
                }
                rows.filter { it.coverage == Coverage.FAILING }.forEach { add("${it.requirement.id} has ${it.failed} failing test(s)") }
                rows
                    .filter { it.coverage == Coverage.NOT_COVERED && it.requirement.risk == Risk.HIGH }
                    .forEach { add("${it.requirement.id} is high-risk and has no passing automated test") }
            }
}

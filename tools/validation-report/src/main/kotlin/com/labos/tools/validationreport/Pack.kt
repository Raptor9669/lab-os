package com.labos.tools.validationreport

import com.labos.testkit.RequirementResult
import java.time.LocalDate

/** Which build a pack is for. */
data class Release(
    val version: String,
    val commit: String,
    val builtOn: LocalDate,
    /** Built from uncommitted changes: a draft, never a release. */
    val draft: Boolean,
    /** Built for a lab's go-live, which adds the lab's own verification (ADR-095). */
    val goLive: Boolean,
)

/** The end-to-end journeys' requirement results, and the commit they ran on. */
data class Journeys(
    val commit: String?,
    val results: List<RequirementResult>,
)

/** One item of the lab's own verification: what the lab checks, and where Lab OS keeps its record. */
data class LabCheck(
    val check: String,
    val record: String,
)

/**
 * The release's validation pack (guide §13.5, ADR-095): the registry joined with every test layer's
 * results, the release's changes and notes, and what people check and sign. Its [problems] keep it
 * from being built.
 */
class Pack(
    val release: Release,
    registry: Registry,
    tests: List<RequirementResult>,
    val journeys: Journeys,
    val notes: ReleaseNotes,
    val changes: Changes,
) {
    private val known = registry.requirements.map { it.id }.toSet()

    val traceability = Traceability(registry, tests + journeys.results)

    /** Requirements a person verifies, by a recorded run or by inspection. */
    val checkedByPeople: List<Requirement> = registry.requirements.filter { it.verify != Verification.AUTOMATED }

    /** How many requirements the tests that `check` runs verify, with a passing test each. */
    val verifiedByTests: Int = verifiedBy(tests)

    /** How many requirements the end-to-end journeys verify, with a passing journey each. */
    val verifiedByJourneys: Int = verifiedBy(journeys.results)

    val problems: List<String> =
        buildList {
            addAll(traceability.problems)
            if (journeys.results.isEmpty()) add("There are no end-to-end journey results: run the journeys on this commit first")
            if (journeys.results.isNotEmpty() && journeys.commit != release.commit) {
                add("The journeys ran on ${journeys.commit ?: "an unknown commit"}, not on ${release.commit}")
            }
            addAll(notes.problems)
            (notes.requirements - known).sorted().forEach { add("The release notes name $it, which is not in the registry") }
        }

    private fun verifiedBy(results: List<RequirementResult>): Int =
        results
            .filter { it.status == RequirementResult.Status.PASSED && it.requirement in known }
            .map { it.requirement }
            .toSet()
            .size

    companion object {
        /** The lab's own verification before it goes live (plan §5.5, §9.4, ADR-095). */
        val LAB_CHECKS: List<LabCheck> =
            listOf(
                LabCheck(
                    "Each test in the catalogue, with its parameters, units, ranges and formulas, approved by a signatory",
                    "Catalogue: each test version's approval",
                ),
                LabCheck(
                    "Each analyzer interface and each mapping of its codes to tests approved, after a run of known samples",
                    "Analyzers: each interface's and mapping's approval",
                ),
                LabCheck("The Westgard rules of each test reviewed, and QC targets set from the lab's own runs", "QC set-up"),
                LabCheck(
                    "A LIS verification passed at each site: the analyzer's, stored and printed values compared",
                    "LIS verification (ADR-085)",
                ),
                LabCheck(
                    "A parallel run of at least 4 weeks, with every difference in results, flags and report content explained",
                    "Parallel run (ADR-094)",
                ),
                LabCheck("Earlier results migrated, and a sample of them checked against the old LIS", "Earlier results (ADR-093)"),
                LabCheck(
                    "A downtime drill: a shift without the internet, labels from the downtime kit, and the work back-entered",
                    "Downtime and back-entries (ADR-092)",
                ),
                LabCheck("A restore drill within the recovery targets", "The restore drill's record (plan §6.6)"),
                LabCheck("Each report layout compared with its approved golden baseline", "Golden baselines (ADR-029)"),
                LabCheck("Staff trained in their roles, and their accounts given only those roles", "Staff and roles"),
            )
    }
}

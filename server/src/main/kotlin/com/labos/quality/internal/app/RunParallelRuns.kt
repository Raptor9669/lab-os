package com.labos.quality.internal.app

import com.labos.platform.ActorContext
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.CsvRead
import com.labos.platform.Entitlements
import com.labos.platform.FieldError
import com.labos.platform.Ids
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import com.labos.platform.StaffNames
import com.labos.platform.UserId
import com.labos.platform.nowMicros
import com.labos.quality.ComparableResults
import com.labos.quality.internal.QualityFeatures
import com.labos.quality.internal.QualityPermissions
import com.labos.quality.internal.db.ParallelRunRepository
import com.labos.quality.internal.domain.DifferenceExplained
import com.labos.quality.internal.domain.InvalidExplanation
import com.labos.quality.internal.domain.InvalidParallelRun
import com.labos.quality.internal.domain.ParallelRun
import com.labos.quality.internal.domain.ParallelRunDifference
import com.labos.quality.internal.domain.ParallelRunRules
import com.labos.quality.internal.files.ParallelRunCsv
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.util.UUID

/** Parallel-run comparisons, the latest first, with who ran each. */
internal data class ParallelRuns(
    val items: List<ParallelRun>,
    val names: Map<UserId, String>,
)

/** A comparison with the differences asked for, and who ran it and explained them. */
internal data class ParallelRunDetails(
    val run: ParallelRun,
    val differences: List<ParallelRunDifference>,
    /** Whether the comparison has more of the differences asked for than are listed. */
    val more: Boolean,
    val names: Map<UserId, String>,
)

/**
 * The parallel-run comparison (REQ-QUAL-011, REQ-QUAL-012, ADR-094): the old LIS's export compared
 * with Lab OS's values as they are now, kept as found, and each difference explained once. It
 * covers the whole lab, as the parallel run does.
 */
@Service
internal class RunParallelRuns(
    private val entitlements: Entitlements,
    private val policy: Policy,
    private val results: ComparableResults,
    private val runs: ParallelRunRepository,
    private val names: StaffNames,
    private val auditLog: AuditLog,
    private val clock: Clock,
) {
    /** Compares [csv], the old LIS's export, with Lab OS's values. */
    @Transactional
    fun compare(csv: String): ParallelRun {
        entitlements.require(QualityFeatures.QC)
        policy.require(QualityPermissions.RUN_PARALLEL_RUNS, Purpose.QUALITY)
        val earlier =
            when (val read = ParallelRunCsv.read(csv)) {
                is CsvRead.Rows -> read.rows
                is CsvRead.Invalid -> throw InvalidParallelRun(read.errors)
            }
        val comparison = ParallelRunRules.compare(earlier, results.ofSamples(earlier.mapTo(HashSet()) { it.sampleId }))
        val run =
            ParallelRun(
                id = Ids.new(),
                rows = earlier.size,
                samples = comparison.samples,
                matched = comparison.matched,
                differences = comparison.differences.size,
                unexplained = comparison.differences.size,
                createdAt = clock.nowMicros(),
                createdBy = actor(),
            )
        runs.insert(run, comparison.differences)
        audit(
            "quality.parallel-run.compared",
            "quality.parallel-run",
            run.id,
            mapOf("rows" to run.rows, "samples" to run.samples, "matched" to run.matched, "differences" to run.differences),
        )
        return run
    }

    /** Explains [runId]'s difference [differenceId] with [explanation], once. */
    @Transactional
    fun explain(
        runId: UUID,
        differenceId: UUID,
        explanation: String,
    ): ParallelRunDifference {
        viewable()
        val difference = runs.lockDifference(runId, differenceId) ?: throw ResourceNotFound("parallel-run-difference")
        if (difference.explanation != null) throw DifferenceExplained()
        val text = explanation.trim()
        if (text.isEmpty()) throw InvalidExplanation(listOf(FieldError("explanation", "Required")))
        if (text.length > ParallelRunRules.MAX_EXPLANATION) throw InvalidExplanation(listOf(FieldError("explanation", "Size")))
        val explained = ParallelRunDifference.Explanation(text, clock.nowMicros(), actor())
        runs.explain(differenceId, explained.text, explained.at, explained.by)
        audit(
            "quality.parallel-run.difference-explained",
            "quality.parallel-run-difference",
            differenceId,
            mapOf("run" to runId, "kind" to difference.found.kind.code),
        )
        return difference.copy(explanation = explained)
    }

    /** The latest comparisons. */
    @Transactional(readOnly = true)
    fun latest(): ParallelRuns {
        viewable()
        val items = runs.latest(LISTED)
        return ParallelRuns(items, names.of(items.mapTo(HashSet()) { it.createdBy }))
    }

    /** Comparison [id] with its differences in the order found, only those unexplained if [unexplainedOnly]. */
    @Transactional(readOnly = true)
    fun details(
        id: UUID,
        unexplainedOnly: Boolean,
    ): ParallelRunDetails {
        viewable()
        val run = runs.find(id) ?: throw ResourceNotFound("parallel-run")
        val differences = runs.differences(id, unexplainedOnly, MAX_DIFFERENCES + 1)
        val shown = differences.take(MAX_DIFFERENCES)
        val people = shown.mapNotNullTo(HashSet()) { it.explanation?.by } + run.createdBy
        return ParallelRunDetails(run, shown, differences.size > MAX_DIFFERENCES, names.of(people))
    }

    private fun viewable() {
        entitlements.requireReadable(QualityFeatures.QC)
        policy.require(QualityPermissions.EXPLAIN_DIFFERENCES, Purpose.QUALITY)
    }

    private fun actor(): UserId = checkNotNull(ActorContext.current().userId) { "Staff run and explain parallel runs" }

    private fun audit(
        action: String,
        entityType: String,
        entityId: UUID,
        detail: Map<String, Any>,
    ) {
        auditLog.record(AuditEntry(action, entityType, entityId, Purpose.QUALITY, detail = detail))
    }

    private companion object {
        const val LISTED = 50

        /** The most differences listed at once; explaining them brings the next into the list. */
        const val MAX_DIFFERENCES = 500
    }
}

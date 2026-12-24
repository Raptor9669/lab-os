package com.labos.quality.internal.app

import com.labos.instruments.Analyzers
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import com.labos.platform.nowMicros
import com.labos.quality.MeasuredResult
import com.labos.quality.MeasuredResults
import com.labos.quality.QcSubject
import com.labos.quality.internal.QualityPermissions
import com.labos.quality.internal.db.QcRunRepository
import com.labos.quality.internal.domain.QcRun
import com.labos.quality.internal.domain.QcViolation
import com.labos.quality.internal.domain.SharedCodes
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.UUID

/** The results a QC failure puts in doubt: those measured since the last good run, until the one that resolved it. */
internal data class ResultsAtRisk(
    /** When the last run that passed before the failure was made; null when none is known. */
    val lastGoodRunAt: Instant?,
    val from: Instant,
    /** Until when; null while the violation is open and results are still being measured. */
    val until: Instant?,
    val results: List<MeasuredResult>,
    /** Whether there are earlier ones than those listed. */
    val more: Boolean,
) {
    /** Whether any of them was validated, so it may be on a report. */
    val anyValidated: Boolean get() = more || results.any { it.validatedAt != null }
}

/**
 * The results to review after a QC failure (REQ-QUAL-016, ADR-126): a fault found by a run may have
 * been there since the last run that passed, so what the analyzer measured in between is in doubt.
 */
@Service
internal class FindResultsAtRisk(
    private val policy: Policy,
    private val runs: QcRunRepository,
    private val analyzers: Analyzers,
    private val measured: MeasuredResults,
    private val clock: Clock,
) {
    @Transactional(readOnly = true)
    fun of(violationId: UUID): ResultsAtRisk {
        policy.require(QualityPermissions.VIEW, Purpose.QUALITY)
        val violation = runs.findViolation(violationId) ?: throw ResourceNotFound("qc-violation")
        val analyzer = analyzers.find(listOf(violation.analyzerId))[violation.analyzerId]
        if (analyzer == null || !policy.allows(QualityPermissions.VIEW, analyzer.siteId)) throw ResourceNotFound("qc-violation")
        val resolvedBy = violation.resolution?.let { runs.find(it.runId) }
        return since(violation, checkNotNull(runs.find(violation.runId)), resolvedBy)
    }

    /** What [failed], which raised [violation], puts in doubt, up to [passing], or up to now while there is none. */
    @Transactional(readOnly = true)
    fun since(
        violation: QcViolation,
        failed: QcRun,
        passing: QcRun?,
    ): ResultsAtRisk {
        val subject = QcSubject(violation.analyzerId, violation.testId)
        val passed = runs.passedBefore(subject, failed.runAt, EARLIER_RUNS)
        val lastGood = passed.firstOrNull { it.answers(failed, passed) }?.runAt
        val from = lastGood ?: failed.runAt.minus(NO_GOOD_RUN)
        val until = passing?.runAt ?: clock.nowMicros()
        // What the same codes measured for other tests is in as much doubt (ADR-144).
        val shared = SharedCodes(analyzers.codes(subject.analyzerId)).parametersWith(subject.testId, failed.rejectedParameters)
        val found = shared.map { (test, codes) -> measured.measured(QcSubject(subject.analyzerId, test), codes, from, until, MOST) }
        val results = found.flatMap { it.results }.sortedBy { it.measuredAt }
        return ResultsAtRisk(lastGood, from, passing?.runAt, results.takeLast(MOST), found.any { it.more } || results.size > MOST)
    }

    private companion object {
        /** The passing runs before the failure that are looked through for one that ran what failed. */
        const val EARLIER_RUNS = 50

        /** The most results listed. */
        const val MOST = 500

        /** How far back to look when no earlier run passed. */
        val NO_GOOD_RUN: Duration = Duration.ofDays(31)
    }
}

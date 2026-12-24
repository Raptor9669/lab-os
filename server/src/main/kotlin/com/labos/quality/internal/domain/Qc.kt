package com.labos.quality.internal.domain

import com.labos.catalog.TestId
import com.labos.instruments.AnalyzerId
import com.labos.platform.UserId
import java.math.BigDecimal
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** A control material: the lab's name for it, its lot, its level and its expiry (REQ-QUAL-001). */
data class QcMaterial(
    val id: UUID,
    val name: String,
    val lot: String,
    val level: Int,
    val expiresOn: LocalDate,
    val createdAt: Instant,
    val retiredAt: Instant?,
    val version: Int,
) {
    /** Whether a run on [day] may record a value against it: not once retired, nor past its expiry. */
    fun usableOn(day: LocalDate): Boolean = retiredAt == null && !day.isAfter(expiresOn)

    companion object {
        const val MAX_NAME = 100
        const val MAX_LOT = 40
        val LEVELS = 1..6
    }
}

/** The lab's own mean and SD for one parameter of a test on an analyzer with a material (REQ-QUAL-002). */
data class QcTarget(
    val id: UUID,
    val analyzerId: AnalyzerId,
    val testId: TestId,
    val parameterCode: String,
    val materialId: UUID,
    val mean: BigDecimal,
    val sd: BigDecimal,
    val unit: String,
    val source: String,
    val setAt: Instant,
    val setBy: UserId,
) {
    companion object {
        const val MAX_SOURCE = 500

        /** The most significant digits of a mean or SD, and the most decimals. */
        const val MAX_PRECISION = 12
        const val MAX_SCALE = 6

        /** Whether [number] fits a QC value, mean or SD: at most 12 significant digits and 6 decimals. */
        fun fits(number: BigDecimal): Boolean {
            val plain = number.stripTrailingZeros()
            return plain.precision() <= MAX_PRECISION && plain.scale() <= MAX_SCALE
        }
    }
}

/** The rejection rules a test uses: all of them unless someone chose fewer (REQ-QUAL-004). */
data class QcRuleSet(
    val testId: TestId,
    val rules: Set<QcRule>,
    /** Whether someone chose them; false for a test using every rejection rule by default. */
    val chosen: Boolean,
    val updatedAt: Instant?,
    val version: Int,
)

/** A QC run of a test on an analyzer, its values, and what the rules made of it. */
data class QcRun(
    val id: UUID,
    val analyzerId: AnalyzerId,
    val testId: TestId,
    val runAt: Instant,
    val status: RunStatus,
    val recordedAt: Instant,
    /** Who entered it; null when it was read from the analyzer (ADR-123). */
    val recordedBy: UserId?,
    val values: List<QcValue>,
) {
    val fromAnalyzer: Boolean get() = recordedBy == null

    /** The parameters whose values failed a rejection rule. */
    val rejectedParameters: Set<String> get() = rejected.mapTo(mutableSetOf()) { it.first }

    /** The parameters, each at the control level it was run at, whose values failed a rejection rule. */
    private val rejected: Set<Pair<String, Int>>
        get() = values.filter { value -> value.rules.any { it.rejection } }.mapTo(mutableSetOf()) { it.parameterCode to it.level }

    /**
     * Whether this run shows [failed]'s fault fixed: it failed no rejection rule, and it ran every
     * parameter that failed, at the level it failed at. A run of other parameters proves nothing
     * about the one that failed (REQ-QUAL-005). [others] are the passing runs around it: those the
     * analyzer sent just before this one count with it, as each may be of one level (ADR-123).
     */
    fun answers(
        failed: QcRun,
        others: List<QcRun> = emptyList(),
    ): Boolean {
        val withIt = others.filter { fromAnalyzer && it.fromAnalyzer && together(it.runAt, runAt) }
        val ran = (withIt + this).flatMap { it.values }.mapTo(mutableSetOf()) { it.parameterCode to it.level }
        return status != RunStatus.REJECTED && ran.containsAll(failed.rejected)
    }

    companion object {
        /** The most values one run records. */
        const val MAX_VALUES = 60

        /**
         * How far apart an analyzer may run its levels and still have run them together, for the
         * rules that look within a run (ADR-123). A pathologist approves it.
         */
        val TOGETHER: Duration = Duration.ofMinutes(30)

        fun together(
            earlier: Instant,
            later: Instant,
        ): Boolean = !earlier.isAfter(later) && Duration.between(earlier, later) <= TOGETHER
    }
}

/** A value of a run, compared with [target], and the rules it failed. */
data class QcValue(
    val materialId: UUID,
    /** The control level of the material. */
    val level: Int,
    val parameterCode: String,
    val value: BigDecimal,
    val target: QcTarget,
    val z: BigDecimal,
    val rules: Set<QcRule>,
)

/** A rejected run's violation, open until its corrective action is recorded (REQ-QUAL-005). */
data class QcViolation(
    val id: UUID,
    val runId: UUID,
    val analyzerId: AnalyzerId,
    val testId: TestId,
    val rules: Set<QcRule>,
    val raisedAt: Instant,
    val action: CorrectiveAction?,
    val resolution: QcResolution?,
    val version: Int,
) {
    val open: Boolean get() = resolution == null

    companion object {
        /** The most characters of a corrective action, or of what a review of the results found. */
        const val MAX_TEXT = 2000
    }
}

/**
 * What was done about a violation's fault (REQ-QUAL-015). When it changed the analyzer's
 * measurements, as a calibration or a new reagent does, [countsAfresh] says the rules that look at
 * earlier runs start again from here: what was measured before says nothing about it now.
 */
data class CorrectiveAction(
    val text: String,
    val countsAfresh: Boolean,
    val recordedAt: Instant,
    val recordedBy: UserId,
)

/** A violation's end: the later run that passed, and what was found of the results at risk (REQ-QUAL-016). */
data class QcResolution(
    val at: Instant,
    val by: UserId,
    val runId: UUID,
    val resultsReview: String?,
)

package com.labos.quality.internal.domain

import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import java.util.UUID

/**
 * The Westgard rules (Westgard JO, Barry PL, Hunt MR, Groth T. A multi-rule Shewhart chart for
 * quality control in clinical chemistry. Clin Chem 1981;27:493–501), as ADR-083 applies them.
 */
enum class QcRule(
    val code: String,
    /** Whether failing it rejects the run; 1-2s only warns. */
    val rejection: Boolean,
) {
    ONE_2S("1-2s", rejection = false),
    ONE_3S("1-3s", rejection = true),
    TWO_2S("2-2s", rejection = true),
    R_4S("R-4s", rejection = true),
    FOUR_1S("4-1s", rejection = true),
    TEN_X("10x", rejection = true),
    ;

    companion object {
        /** The rejection rules, which a test uses all of until someone chooses fewer (REQ-QUAL-004). */
        val REJECTION: Set<QcRule> = entries.filter { it.rejection }.toSet()

        fun fromCode(code: String): QcRule? = entries.firstOrNull { it.code == code }
    }
}

/**
 * A QC value compared with a target: how far it is from the mean, kept exactly, so a value exactly
 * on a limit is never pushed over it by rounding.
 */
data class Deviation(
    val value: BigDecimal,
    val mean: BigDecimal,
    val sd: BigDecimal,
) {
    init {
        require(sd.signum() > 0) { "An SD is above 0" }
    }

    private val difference: BigDecimal = value.subtract(mean)

    /** +1 when more than [sds] SD above the mean, −1 when more than [sds] below, else 0. */
    fun beyond(sds: Int): Int {
        val limit = sd.multiply(BigDecimal(sds))
        return when {
            difference > limit -> 1
            difference < limit.negate() -> -1
            else -> 0
        }
    }

    /** The side of the mean the value is on: +1, −1, or 0 on the mean itself. */
    val side: Int get() = difference.signum()

    /** How many SD from the mean, to [Z_SCALE] decimals, for showing and charting. */
    val z: BigDecimal get() = difference.divide(sd, MathContext.DECIMAL64).setScale(Z_SCALE, RoundingMode.HALF_UP)

    companion object {
        const val Z_SCALE = 3
    }
}

/** One value of a parameter's QC: the material it came from, its level, and its deviation from its target. */
data class QcPoint(
    val materialId: UUID,
    val level: Int,
    val deviation: Deviation,
)

/**
 * Checks a run's values of one parameter against the Westgard rules (REQ-QUAL-003). Every rule is
 * checked on every run; 1-2s always warns, and only the rejection rules in use reject.
 */
object Westgard {
    private const val WARNING_SDS = 2
    private const val REJECTION_SDS = 3
    private const val SHIFT_SDS = 1
    private const val SHIFT_RUN = 4
    private const val MEAN_RUN = 10

    /**
     * The rules each of [run]'s values fails, in [run]'s order: [run] holds one value for each
     * material, in the order of their levels, and [before] the parameter's earlier values on the
     * analyzer, oldest first. [together] are values of other materials the analyzer ran with it but
     * sent apart, which 2-2s and R-4s look at as part of the run (ADR-123). Only 1-2s and the rules
     * of [rules] are reported.
     */
    fun check(
        run: List<QcPoint>,
        before: List<QcPoint>,
        rules: Set<QcRule>,
        together: List<QcPoint> = emptyList(),
    ): List<Set<QcRule>> {
        require((run + together).map { it.materialId }.toSet().size == run.size + together.size) { "A run has one value for each material" }
        val failed = run.map { mutableSetOf<QcRule>() }
        run.forEachIndexed { index, point ->
            if (point.deviation.beyond(WARNING_SDS) != 0) failed[index] += QcRule.ONE_2S
            if (point.deviation.beyond(REJECTION_SDS) != 0) failed[index] += QcRule.ONE_3S
        }
        twoOfTwo(run, before, together, failed)
        range(run, together, failed)
        series(run, before, failed, QcRule.FOUR_1S, SHIFT_RUN) { it.beyond(SHIFT_SDS) }
        series(run, before, failed, QcRule.TEN_X, MEAN_RUN) { it.side }
        return failed.map { each -> each.filterTo(mutableSetOf()) { !it.rejection || it in rules } }
    }

    /** 2-2s: two values beyond 2 SD on the same side, two materials in the run or a material's value and its last. */
    private fun twoOfTwo(
        run: List<QcPoint>,
        before: List<QcPoint>,
        together: List<QcPoint>,
        failed: List<MutableSet<QcRule>>,
    ) {
        for (side in listOf(1, -1)) {
            val beyond = run.indices.filter { run[it].deviation.beyond(WARNING_SDS) == side }
            val besides = together.count { it.deviation.beyond(WARNING_SDS) == side }
            if (beyond.size + besides >= 2) beyond.forEach { failed[it] += QcRule.TWO_2S }
        }
        run.forEachIndexed { index, point ->
            val side = point.deviation.beyond(WARNING_SDS)
            val last = before.lastOrNull { it.materialId == point.materialId }
            if (side != 0 && last?.deviation?.beyond(WARNING_SDS) == side) failed[index] += QcRule.TWO_2S
        }
    }

    /** R-4s: in the run, one material beyond 2 SD above the mean and another beyond 2 SD below. */
    private fun range(
        run: List<QcPoint>,
        together: List<QcPoint>,
        failed: List<MutableSet<QcRule>>,
    ) {
        val sides = run.map { it.deviation.beyond(WARNING_SDS) }
        val all = sides + together.map { it.deviation.beyond(WARNING_SDS) }
        if (1 in all && -1 in all) sides.forEachIndexed { index, side -> if (side != 0) failed[index] += QcRule.R_4S }
    }

    /**
     * A rule of [length] values in a row on the same side, as [sideOf] tells it: within each
     * material across runs, and across materials, ending at each of the run's values. Each of the
     * run's values in a failing row fails it.
     */
    private fun series(
        run: List<QcPoint>,
        before: List<QcPoint>,
        failed: List<MutableSet<QcRule>>,
        rule: QcRule,
        length: Int,
        sideOf: (Deviation) -> Int,
    ) {
        run.forEachIndexed { index, point ->
            val material = before.filter { it.materialId == point.materialId } + point
            if (sameSide(material.takeLast(length), length, sideOf)) failed[index] += rule
            val row = (before + run.subList(0, index + 1)).takeLast(length)
            if (sameSide(row, length, sideOf)) {
                // The row ends with the run's values up to this one: the last of them, as many as fit.
                for (each in maxOf(0, index + 1 - length)..index) failed[each] += rule
            }
        }
    }

    private fun sameSide(
        row: List<QcPoint>,
        length: Int,
        sideOf: (Deviation) -> Int,
    ): Boolean {
        if (row.size < length) return false
        val side = sideOf(row.first().deviation)
        return side != 0 && row.all { sideOf(it.deviation) == side }
    }
}

/** What the rules made of a run: accepted, accepted with a warning, or rejected (REQ-QUAL-003). */
enum class RunStatus(
    val code: String,
) {
    ACCEPTED("accepted"),
    WARNING("warning"),
    REJECTED("rejected"),
    ;

    companion object {
        fun fromCode(code: String): RunStatus = entries.first { it.code == code }

        /** The status of a run whose values failed [failed]. */
        fun of(failed: Collection<QcRule>): RunStatus =
            when {
                failed.any { it.rejection } -> REJECTED
                failed.isNotEmpty() -> WARNING
                else -> ACCEPTED
            }
    }
}

package com.labos.catalog.internal.domain

import com.labos.catalog.RangeSex
import com.labos.catalog.Trimester

/** People a parameter has no reference range for: of [sex], from one day of age up to another, and in [trimester] when it names one. */
internal data class RangeGap(
    val sex: RangeSex,
    val ageFromDays: Int,
    /** The day of age the gap ends before; null for no end. */
    val ageToDays: Int?,
    val trimester: Trimester? = null,
)

/**
 * Whom the ranges of a parameter with a unit leave out (REQ-CATL-017, ADR-129): their values are
 * reported with no range and no flag. A patient recorded as other gets the ranges for anyone only,
 * wherever ranges go by sex, so that isn't a gap of one version.
 */
internal object RangeGaps {
    fun of(parameter: TestParameter): List<RangeGap> {
        if (parameter.decimals == null) return emptyList()
        val (byTrimester, ordinary) = parameter.ranges.partition { it.trimester != null }
        val women = EVERY_AGE.without(ordinary.ages(RangeSex.FEMALE))
        val men = EVERY_AGE.without(ordinary.ages(RangeSex.MALE))
        val both = women.intersect(men.toSet())
        return both.map { it.gap(RangeSex.ANY) } +
            (women - both).map { it.gap(RangeSex.FEMALE) } +
            (men - both).map { it.gap(RangeSex.MALE) } +
            trimesters(byTrimester)
    }

    /** Where one trimester has a range, a patient in another gets none, never an ordinary one (ADR-110). */
    private fun trimesters(ranges: List<ReferenceRange>): List<RangeGap> {
        val ages = joined(ranges.ages(RangeSex.FEMALE))
        return Trimester.entries.flatMap { trimester ->
            val covered = ranges.filter { it.trimester == trimester }.ages(RangeSex.FEMALE)
            ages.flatMap { listOf(it).without(covered) }.map { it.gap(RangeSex.FEMALE, trimester) }
        }
    }

    private fun List<ReferenceRange>.ages(sex: RangeSex): List<Ages> =
        filter { it.sex.meets(sex) }.map { Ages(it.ageFromDays, it.ageToDays ?: Int.MAX_VALUE) }

    private fun List<Ages>.without(covered: List<Ages>): List<Ages> =
        covered.fold(this) { left, each ->
            left.flatMap { ages ->
                listOf(Ages(ages.from, minOf(ages.to, each.from)), Ages(maxOf(ages.from, each.to), ages.to)).filter { it.from < it.to }
            }
        }

    /** [ages] with those that meet or touch made one. */
    private fun joined(ages: List<Ages>): List<Ages> =
        ages.sortedBy { it.from }.fold(emptyList()) { done, next ->
            val last = done.lastOrNull()
            if (last == null || next.from > last.to) done + next else done.dropLast(1) + Ages(last.from, maxOf(last.to, next.to))
        }

    private val EVERY_AGE = listOf(Ages(0, Int.MAX_VALUE))

    /** Days of age, from [from] up to but not including [to]. */
    private data class Ages(
        val from: Int,
        val to: Int,
    ) {
        fun gap(
            sex: RangeSex,
            trimester: Trimester? = null,
        ) = RangeGap(sex, from, to.takeIf { it != Int.MAX_VALUE }, trimester)
    }
}

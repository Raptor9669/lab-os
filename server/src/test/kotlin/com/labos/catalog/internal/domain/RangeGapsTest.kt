package com.labos.catalog.internal.domain

import com.labos.catalog.RangeSex
import com.labos.catalog.Trimester
import com.labos.testkit.Verifies
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import org.junit.jupiter.api.Test
import java.math.BigDecimal

/** Whom a version's ranges leave out (ADR-129). Placeholder ranges: test data, not clinical content. */
internal class RangeGapsTest {
    @Test
    @Verifies("REQ-CATL-017")
    fun `ranges for everyone, together or by sex, leave no gap, and nor does a parameter without a unit`() {
        gaps(range(RangeSex.ANY)).shouldBeEmpty()
        gaps(range(RangeSex.FEMALE), range(RangeSex.MALE)).shouldBeEmpty()
        gaps(range(RangeSex.ANY, 0, CHILD), range(RangeSex.MALE, CHILD), range(RangeSex.FEMALE, CHILD)).shouldBeEmpty()
        RangeGaps.of(parameter().copy(decimals = null)).shouldBeEmpty()
    }

    @Test
    @Verifies("REQ-CATL-017")
    fun `a gap says whose ages have no range, once when it is the same for both sexes`() {
        gaps() shouldContainExactly listOf(RangeGap(RangeSex.ANY, 0, null))
        gaps(range(RangeSex.ANY, CHILD, ADULT), range(RangeSex.ANY, ADULT + 1)) shouldContainExactly
            listOf(RangeGap(RangeSex.ANY, 0, CHILD), RangeGap(RangeSex.ANY, ADULT, ADULT + 1))
        gaps(range(RangeSex.FEMALE, ADULT), range(RangeSex.MALE, CHILD, ADULT)) shouldContainExactly
            listOf(RangeGap(RangeSex.FEMALE, 0, ADULT), RangeGap(RangeSex.MALE, 0, CHILD), RangeGap(RangeSex.MALE, ADULT, null))
    }

    @Test
    @Verifies("REQ-CATL-017")
    fun `where a trimester has a range, one without its own is a gap`() {
        gaps(
            range(RangeSex.ANY),
            range(RangeSex.FEMALE, CHILD, ADULT, Trimester.FIRST),
            range(RangeSex.FEMALE, CHILD, ADULT, Trimester.SECOND),
        ) shouldContainExactly listOf(RangeGap(RangeSex.FEMALE, CHILD, ADULT, Trimester.THIRD))
        gaps(
            range(RangeSex.ANY),
            *Trimester.entries.map { range(RangeSex.FEMALE, CHILD, ADULT, it) }.toTypedArray(),
        ).shouldBeEmpty()
    }

    private fun gaps(vararg ranges: ReferenceRange) = RangeGaps.of(parameter(*ranges))

    private fun parameter(vararg ranges: ReferenceRange) = TestParameter("HB", "Haemoglobin", "HB", decimals = 1, ranges.toList())

    private fun range(
        sex: RangeSex,
        from: Int = 0,
        to: Int? = null,
        trimester: Trimester? = null,
    ) = ReferenceRange(sex, from, to, BigDecimal("12"), BigDecimal("15.5"), "Placeholder", trimester = trimester)

    private companion object {
        const val CHILD = 180
        const val ADULT = 6_570
    }
}

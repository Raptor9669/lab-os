package com.labos.results.internal.domain

import com.labos.catalog.RangeSex
import com.labos.catalog.TestVersionDetails
import com.labos.catalog.Trimester
import com.labos.identity.Sex
import com.labos.orders.VisitSummary
import com.labos.testkit.Verifies
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate

/** Ranges by trimester (ADR-110). Placeholder ranges: test data, not clinical content. */
internal class PregnancyStageTest {
    @Test
    @Verifies("REQ-RSLT-026")
    fun `the trimester is the one on the day the sample was collected, in IST`() {
        stage(weeks = 13, collectedAt = "2026-12-01T06:00:00Z") shouldBe PregnancyStage.FIRST
        stage(weeks = 13, collectedAt = "2026-12-07T18:29:59Z") shouldBe PregnancyStage.FIRST
        stage(weeks = 13, collectedAt = "2026-12-07T18:30:00Z") shouldBe PregnancyStage.SECOND
        stage(weeks = 14, collectedAt = "2026-12-01T06:00:00Z") shouldBe PregnancyStage.SECOND
        stage(weeks = 27, collectedAt = "2026-12-07T06:00:00Z") shouldBe PregnancyStage.SECOND
        stage(weeks = 27, collectedAt = "2026-12-08T06:00:00Z") shouldBe PregnancyStage.THIRD
        // A sample's paper collection time may be the evening before the visit's day.
        stage(weeks = 14, collectedAt = "2026-11-30T06:00:00Z") shouldBe PregnancyStage.SECOND
        stage(weeks = null, collectedAt = "2026-12-01T06:00:00Z") shouldBe PregnancyStage.UNKNOWN
        PregnancyStage.of(null, Instant.parse("2026-12-01T06:00:00Z")) shouldBe PregnancyStage.NONE
    }

    @Test
    @Verifies("REQ-RSLT-026")
    fun `a pregnant patient gets the range for their trimester, and never an ordinary one in its place`() {
        fun low(
            pregnancy: PregnancyStage,
            sex: Sex = Sex.FEMALE,
            ageDays: Int = ADULT,
        ) = ResultRules.range(BY_TRIMESTER, PatientBasis(sex, ageDays, pregnancy))?.low?.toPlainString()

        low(PregnancyStage.NONE) shouldBe "12"
        low(PregnancyStage.FIRST) shouldBe "11"
        low(PregnancyStage.SECOND) shouldBe "10"
        // No range for the third trimester, or for one nobody recorded.
        low(PregnancyStage.THIRD) shouldBe null
        low(PregnancyStage.UNKNOWN) shouldBe null
        // A trimester's range is for women: a pregnant patient recorded as other gets none, not an ordinary one.
        low(PregnancyStage.FIRST, Sex.OTHER) shouldBe null
        // Where the version has no range by trimester for the patient's age, pregnancy changes nothing.
        low(PregnancyStage.FIRST, ageDays = OLDER) shouldBe "12"
        ResultRules.range(ORDINARY, PatientBasis(Sex.FEMALE, ADULT, PregnancyStage.UNKNOWN))?.low shouldBe BigDecimal("12")
    }

    @Test
    @Verifies("REQ-RSLT-026", "REQ-RSLT-004")
    fun `a pregnant patient with no range for their trimester is held to the tightest critical limits, and others never to one's`() {
        fun flag(
            value: String,
            pregnancy: PregnancyStage,
            sex: Sex = Sex.FEMALE,
        ) = ResultRules.evaluate(value, BY_TRIMESTER, PatientBasis(sex, ADULT, pregnancy)).flag

        flag("7.5", PregnancyStage.UNKNOWN) shouldBe Flag.CRITICAL_LOW
        flag("10.5", PregnancyStage.UNKNOWN) shouldBe Flag.NO_RANGE
        flag("7.5", PregnancyStage.NONE) shouldBe Flag.LOW
        flag("10.5", PregnancyStage.SECOND) shouldBe Flag.NORMAL
        flag("10.5", PregnancyStage.NONE) shouldBe Flag.LOW
    }

    private fun stage(
        weeks: Int?,
        collectedAt: String,
    ) = PregnancyStage.of(VisitSummary.Pregnancy(weeks, LocalDate.of(2026, 12, 1)), Instant.parse(collectedAt))

    private companion object {
        const val ADULT = 10_000
        const val OLDER = 20_000

        fun range(
            sex: RangeSex,
            low: String,
            criticalLow: String,
            trimester: Trimester? = null,
        ) = TestVersionDetails.Range(
            sex,
            ageFromDays = 0,
            ageToDays = if (trimester == null) null else OLDER,
            low = BigDecimal(low),
            high = BigDecimal("15.5"),
            source = "Placeholder",
            criticalLow = BigDecimal(criticalLow),
            trimester = trimester,
        )

        val ORDINARY =
            TestVersionDetails.Parameter("HB", "Haemoglobin", "g/dL", 1, ranges = listOf(range(RangeSex.ANY, "12", "7")))
        val BY_TRIMESTER =
            ORDINARY.copy(
                ranges =
                    ORDINARY.ranges +
                        range(RangeSex.FEMALE, "11", "8", Trimester.FIRST) +
                        range(RangeSex.FEMALE, "10", "8", Trimester.SECOND),
            )
    }
}

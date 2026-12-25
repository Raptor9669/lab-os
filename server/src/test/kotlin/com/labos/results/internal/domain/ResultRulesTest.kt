package com.labos.results.internal.domain

import com.labos.catalog.Formula
import com.labos.catalog.RangeSex
import com.labos.catalog.TestId
import com.labos.catalog.TestVersionDetails
import com.labos.identity.Sex
import com.labos.instruments.AnalyzerId
import com.labos.instruments.InstrumentResultId
import com.labos.platform.FieldError
import com.labos.platform.UserId
import com.labos.testkit.Verifies
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Instant
import java.util.UUID

/** How values are reported and flagged against the version's ranges (ADR-044). Placeholder ranges: test data, not clinical content. */
internal class ResultRulesTest {
    @Test
    @Verifies("REQ-RSLT-003")
    fun `the range used is the one for the patient's sex and age, and a patient recorded as other gets ranges for anyone only`() {
        ResultRules.range(HAEMOGLOBIN, PatientBasis(Sex.FEMALE, ADULT))?.low shouldBe BigDecimal("12")
        ResultRules.range(HAEMOGLOBIN, PatientBasis(Sex.MALE, ADULT))?.low shouldBe BigDecimal("13")
        ResultRules.range(HAEMOGLOBIN, PatientBasis(Sex.OTHER, ADULT)) shouldBe null
        ResultRules.range(HAEMOGLOBIN, PatientBasis(Sex.MALE, NEWBORN))?.low shouldBe BigDecimal("14")
        ResultRules.range(HAEMOGLOBIN, PatientBasis(Sex.OTHER, NEWBORN))?.low shouldBe BigDecimal("14")
        ResultRules.range(HAEMOGLOBIN, PatientBasis(Sex.FEMALE, CHILD_FROM)) shouldBe null
    }

    @Test
    @Verifies("REQ-RSLT-029")
    fun `a patient whose age isn't known for certain gets a range only when it holds for every age they may be`() {
        fun low(
            from: Int,
            to: Int,
            parameter: TestVersionDetails.Parameter = HAEMOGLOBIN,
        ) = ResultRules.range(parameter, PatientBasis(Sex.FEMALE, from, ageFromDays = from, ageToDays = to))?.low?.toPlainString()

        low(ADULT, ADULT + 364) shouldBe "12"
        // Some of the ages they may be have another range, or none.
        low(CHILD_FROM - 1, CHILD_FROM) shouldBe null
        low(NEWBORN, ADULT) shouldBe null
        // Two ranges with the same limits, side by side, are as good as one; with a day between them they aren't.
        val adult = HAEMOGLOBIN.ranges.single { it.sex == RangeSex.FEMALE }

        fun split(second: Int) =
            HAEMOGLOBIN.copy(
                ranges = listOf(adult.copy(ageToDays = ADULT), adult.copy(ageFromDays = second, low = BigDecimal("12.0"))),
            )
        low(ADULT - 10, ADULT + 10, split(ADULT)) shouldBe "12"
        low(ADULT - 10, ADULT + 10, split(ADULT + 1)) shouldBe null
    }

    @Test
    @Verifies("REQ-RSLT-029", "REQ-RSLT-004")
    fun `a patient whose age isn't known for certain is held to the tightest critical limits of every age they may be`() {
        val adult = WITH_CRITICAL_LIMITS.ranges.first { it.sex != RangeSex.MALE }
        val parameter =
            WITH_CRITICAL_LIMITS.copy(
                ranges =
                    listOf(
                        adult.copy(ageFromDays = 0, ageToDays = ADULT, criticalLow = BigDecimal("7")),
                        adult.copy(ageFromDays = ADULT, ageToDays = null, low = BigDecimal("12.5"), criticalLow = BigDecimal("8")),
                    ),
            )

        fun flag(value: String) =
            ResultRules.evaluate(value, parameter, PatientBasis(Sex.FEMALE, ADULT, ageFromDays = ADULT - 1, ageToDays = ADULT + 1)).flag

        flag("7.5") shouldBe Flag.CRITICAL_LOW
        flag("13") shouldBe Flag.NO_RANGE
    }

    @Test
    @Verifies("REQ-RSLT-030")
    fun `a value sent without a unit is looked at on its own, unless the lab vouched for the unit it is in`() {
        fun sent(
            units: String,
            assumed: String? = null,
        ) = revision(Flag.NORMAL).copy(analyzer = analyzer("N").copy(units = units, assumedUnit = assumed))

        listOf(sent("g/dL"), sent("", "g/dL"), sent(" ", "g/dL")).map { it.needsReview } shouldBe listOf(false, false, false)
        listOf(sent(""), sent(" ")).map { it.unitMissing to it.needsReview } shouldBe listOf(true to true, true to true)
        // A parameter reported as its text has no unit to miss.
        sent("").copy(evaluation = Evaluation("Positive", null, Flag.NORMAL, null)).needsReview shouldBe false
        listOf("", " ").map { ResultRules.evaluate("25", HAEMOGLOBIN, PatientBasis(Sex.FEMALE, ADULT), it).flag }.toSet() shouldBe
            setOf(Flag.UNIT_MISSING)
        // The parameter's unit changed since the mapping was approved: the lab vouched for another one.
        ResultRules.evaluate("13", HAEMOGLOBIN, PatientBasis(Sex.FEMALE, ADULT), sent("", "g/L").analyzer?.unit).flag shouldBe
            Flag.UNIT_MISMATCH
    }

    @Test
    @Verifies("REQ-RSLT-027")
    fun `a reflex rule reads a flagged value, or one its limits settle, and never one nobody could compare`() {
        val abnormal =
            TestVersionDetails.Reflex(
                TestId(UUID.randomUUID()),
                abnormal = true,
                below = null,
                above = null,
                source = "Placeholder",
            )
        val past = abnormal.copy(abnormal = false, below = BigDecimal("10"), above = BigDecimal("16"))

        fun calls(
            rule: TestVersionDetails.Reflex,
            value: String,
            sex: Sex = Sex.FEMALE,
        ) = ResultRules.callsFor(rule, evaluate(value, sex = sex), decimals = 1)

        listOf("11.9", "15.6").map { calls(abnormal, it) } shouldBe listOf(true, true)
        calls(abnormal, "13") shouldBe false
        calls(abnormal, "11.9", Sex.OTHER) shouldBe false
        listOf("9.9", "16.1", "<9", ">16").map { calls(past, it) } shouldBe listOf(true, true, true, true)
        listOf("10", "16", "<12", "***").map { calls(past, it) } shouldBe listOf(false, false, false, false)
        // The rule's own limits need no range for the patient.
        calls(past, "9.9", Sex.OTHER) shouldBe true
    }

    @Test
    @Verifies("REQ-RSLT-003")
    fun `a value is rounded half up to its decimals, then flagged against the range used, limits included`() {
        evaluate("11.95").let {
            it.reported shouldBe "12.0"
            it.flag shouldBe Flag.NORMAL
            it.range shouldBe RangeUsed(BigDecimal("12"), BigDecimal("15.5"))
            it.unit shouldBe "g/dL"
        }
        evaluate("11.94").let {
            it.reported shouldBe "11.9"
            it.flag shouldBe Flag.LOW
        }
        evaluate("15.5").flag shouldBe Flag.NORMAL
        evaluate("15.55").let {
            it.reported shouldBe "15.6"
            it.flag shouldBe Flag.HIGH
        }
        evaluate(" 13 ").reported shouldBe "13.0"
        evaluate(".5").reported shouldBe "0.5"
        evaluate("13", sex = Sex.OTHER).let {
            it.flag shouldBe Flag.NO_RANGE
            it.range shouldBe null
        }
        ResultRules.evaluate("250", ONE_SIDED, PatientBasis(Sex.FEMALE, ADULT)).flag shouldBe Flag.HIGH
        ResultRules.evaluate("5", ONE_SIDED, PatientBasis(Sex.FEMALE, ADULT)).flag shouldBe Flag.NORMAL
    }

    @Test
    @Verifies("REQ-RSLT-004")
    fun `a value that isn't a plain number, or came in another unit, is never flagged normal`() {
        listOf(">0.1", "***", "12.5.1", "1e3", "13 g/dL").forEach { value ->
            evaluate(value).let {
                it.flag shouldBe Flag.NOT_NUMERIC
                it.reported shouldBe value.trim()
            }
        }
        evaluate("13.0", analyzerUnits = "g/L").let {
            it.flag shouldBe Flag.UNIT_MISMATCH
            it.range shouldBe null
            it.reported shouldBe "13.0"
        }
        evaluate("13.0", analyzerUnits = "g/dL").flag shouldBe Flag.NORMAL
        evaluate("13.0", analyzerUnits = "").let {
            it.flag shouldBe Flag.UNIT_MISSING
            it.range shouldBe null
        }
    }

    @Test
    fun `a parameter without a unit is reported as its text, with no flag`() {
        ResultRules.evaluate(" B Positive ", BLOOD_GROUP, PatientBasis(Sex.FEMALE, ADULT)) shouldBe
            Evaluation("B Positive", null, null, null)
    }

    @Test
    @Verifies("REQ-RSLT-002")
    fun `an entered value needs a reason when it replaces one`() {
        ResultRules.checkEntry(" 13.2 ", null, replaces = false, HAEMOGLOBIN) shouldBe ("13.2" to null)
        ResultRules.checkEntry("13.2", " Diluted ", replaces = true, HAEMOGLOBIN) shouldBe ("13.2" to "Diluted")
        ResultRules.checkEntry("13.2", "Ignored", replaces = false, HAEMOGLOBIN) shouldBe ("13.2" to null)
        shouldThrow<InvalidValue> {
            ResultRules.checkEntry("13.2", " ", replaces = true, HAEMOGLOBIN)
        }.fieldErrors.map { it.field } shouldContainExactly
            listOf("reason")
        shouldThrow<InvalidValue> {
            ResultRules.checkEntry("", null, replaces = false, HAEMOGLOBIN)
        }.fieldErrors.map { it.field } shouldContainExactly
            listOf("value")
        shouldThrow<InvalidValue> { ResultRules.checkEntry("1".repeat(ResultRules.MAX_ENTERED + 1), null, replaces = false, HAEMOGLOBIN) }
        shouldThrow<InvalidValue> { ResultRules.checkEntry("13\u0007", null, replaces = false, HAEMOGLOBIN) }
    }

    @Test
    @Verifies("REQ-RSLT-004")
    fun `a value typed for a parameter with a unit is a number, or one behind a limit sign, and never other text`() {
        listOf("13.2", "-2", ".5", "<0.1", ">1000", "<= 5", ">=20.5").forEach { value ->
            ResultRules.checkEntry(value, null, replaces = false, HAEMOGLOBIN) shouldBe (value to null)
        }
        listOf("abc", "***", "12.5.1", "1e3", "13 g/dL", "<", "< abc", "=5", "<<5").forEach { value ->
            shouldThrow<InvalidValue> { ResultRules.checkEntry(value, null, replaces = false, HAEMOGLOBIN) }
                .fieldErrors
                .map { "${it.field} ${it.code}" } shouldContainExactly listOf("value NotNumeric")
        }
        shouldThrow<InvalidValue> { ResultRules.checkEntry("abc", null, replaces = false, HAEMOGLOBIN, RevisionKind.DILUTION, 10) }
            .fieldErrors
            .map { "${it.field} ${it.code}" } shouldContainExactly listOf("value NotNumeric")
        // A parameter without a unit still takes its text.
        ResultRules.checkEntry("B Positive", null, replaces = false, BLOOD_GROUP) shouldBe ("B Positive" to null)
    }

    @Test
    @Verifies("REQ-RSLT-011")
    fun `a rerun must replace a value, and a dilution of a plain number with a unit needs a factor from 2 to 10,000`() {
        ResultRules.checkEntry("13.2", "Clotted", replaces = true, HAEMOGLOBIN, RevisionKind.RERUN) shouldBe ("13.2" to "Clotted")
        ResultRules.checkEntry("1.32", null, replaces = false, HAEMOGLOBIN, RevisionKind.DILUTION, 10) shouldBe ("1.32" to null)
        ResultRules.diluted("1.32", 10) shouldBe "13.20"
        ResultRules.diluted("0.5", 10_000) shouldBe "5000.0"

        fun errors(
            value: String,
            parameter: TestVersionDetails.Parameter,
            kind: RevisionKind,
            factor: Int?,
            replaces: Boolean = true,
        ) = shouldThrow<InvalidValue> { ResultRules.checkEntry(value, "Why", replaces, parameter, kind, factor) }
            .fieldErrors
            .map { "${it.field} ${it.code}" }

        errors("13.2", HAEMOGLOBIN, RevisionKind.RERUN, null, replaces = false) shouldContainExactly listOf("repeat NothingToRepeat")
        errors("13.2", HAEMOGLOBIN, RevisionKind.RERUN, 10) shouldContainExactly listOf("dilutionFactor NotAllowed")
        errors("1.3", HAEMOGLOBIN, RevisionKind.DILUTION, null) shouldContainExactly listOf("dilutionFactor Required")
        errors("1.3", HAEMOGLOBIN, RevisionKind.DILUTION, 1) shouldContainExactly listOf("dilutionFactor Range")
        errors("1.3", HAEMOGLOBIN, RevisionKind.DILUTION, ResultRules.MAX_DILUTION + 1) shouldContainExactly listOf("dilutionFactor Range")
        errors(">20", HAEMOGLOBIN, RevisionKind.DILUTION, 10) shouldContainExactly listOf("value Format")
        errors("B Positive", BLOOD_GROUP, RevisionKind.DILUTION, 10) shouldContainExactly listOf("dilutionFactor NotAllowed")
    }

    @Test
    @Verifies("REQ-RSLT-013")
    fun `a calculated parameter takes no value by hand`() {
        val calculated = HAEMOGLOBIN.copy(calculation = TestVersionDetails.Calculation(Formula.parse("{TC} - {HDL}"), "Placeholder"))
        shouldThrow<InvalidValue> { ResultRules.checkEntry("13.2", null, replaces = false, calculated) }
            .fieldErrors
            .map { "${it.field} ${it.code}" } shouldContainExactly listOf("value Calculated")
    }

    @Test
    @Verifies("REQ-RSLT-012")
    fun `a delta check fails on a change above the largest change or the percent, and checks no percent of a last value of 0`() {
        val previous = PreviousValue(BigDecimal("10.0"), UUID.randomUUID(), Instant.parse("2026-12-01T05:00:00Z"))
        val both = TestVersionDetails.Delta(BigDecimal("2"), 15, 30, "Placeholder")

        DeltaCheck.of(BigDecimal("11.5"), previous, both).failed shouldBe false
        DeltaCheck.of(BigDecimal("12.0"), previous, both).failed shouldBe true
        DeltaCheck.of(BigDecimal("8.4"), previous, TestVersionDetails.Delta(null, 15, 30, "Placeholder")).failed shouldBe true
        DeltaCheck.of(BigDecimal("8.5"), previous, TestVersionDetails.Delta(null, 15, 30, "Placeholder")).failed shouldBe false
        DeltaCheck.of(
            BigDecimal("9"),
            previous.copy(value = BigDecimal.ZERO),
            TestVersionDetails.Delta(null, 15, 30, "Placeholder"),
        ).failed shouldBe
            false
        DeltaCheck.of(BigDecimal("12.0"), previous, both).let {
            it.previousValue shouldBe BigDecimal("10.0")
            it.previousResultId shouldBe previous.resultId
            it.previousMigrated shouldBe false
            it.maxChange shouldBe BigDecimal("2")
            it.maxPercent shouldBe 15
            it.withinDays shouldBe 30
        }
    }

    @Test
    @Verifies("REQ-RSLT-009")
    fun `a value beyond a critical limit is flagged critical, and the limit itself is not, and the limits used are kept`() {
        val critical = WITH_CRITICAL_LIMITS

        fun flag(value: String) = ResultRules.evaluate(value, critical, PatientBasis(Sex.FEMALE, ADULT)).flag

        flag("6.9") shouldBe Flag.CRITICAL_LOW
        flag("7.0") shouldBe Flag.LOW
        flag("20.0") shouldBe Flag.HIGH
        flag("20.04") shouldBe Flag.HIGH
        flag("20.05") shouldBe Flag.CRITICAL_HIGH
        ResultRules.evaluate("6.9", critical, PatientBasis(Sex.FEMALE, ADULT)).range shouldBe
            RangeUsed(BigDecimal("12.0"), BigDecimal("15.5"), BigDecimal("7.0"), BigDecimal("20.0"))
        Flag.entries.filter { it.critical } shouldContainExactly listOf(Flag.CRITICAL_LOW, Flag.CRITICAL_HIGH)
    }

    @Test
    @Verifies("REQ-RSLT-022")
    fun `a value behind a limit sign is flagged where the sign settles it, kept as it came, and not numeric otherwise`() {
        fun flag(value: String) = ResultRules.evaluate(value, WITH_CRITICAL_LIMITS, PatientBasis(Sex.FEMALE, ADULT)).flag

        flag(">20") shouldBe Flag.CRITICAL_HIGH
        flag(">= 20") shouldBe Flag.HIGH
        flag(">=20.1") shouldBe Flag.CRITICAL_HIGH
        flag(">15.5") shouldBe Flag.HIGH
        flag(">=15.5") shouldBe Flag.NOT_NUMERIC
        flag(">12") shouldBe Flag.NOT_NUMERIC
        flag("<7") shouldBe Flag.CRITICAL_LOW
        flag("<=7") shouldBe Flag.LOW
        flag("<7.5") shouldBe Flag.LOW
        flag("<12") shouldBe Flag.LOW
        flag("<=12") shouldBe Flag.NOT_NUMERIC
        flag("<13") shouldBe Flag.NOT_NUMERIC
        ResultRules.evaluate(" >= 20.15 ", WITH_CRITICAL_LIMITS, PatientBasis(Sex.FEMALE, ADULT)).reported shouldBe ">= 20.15"
        // With no range a sign settles nothing, and a version without critical limits rings at nothing.
        evaluate(">500", sex = Sex.OTHER).flag shouldBe Flag.NOT_NUMERIC
        evaluate(">500").flag shouldBe Flag.HIGH
    }

    @Test
    @Verifies("REQ-RSLT-022")
    fun `a patient no one range applies to is held to the tightest critical limits of the ranges that might`() {
        fun range(
            sex: RangeSex,
            from: Int,
            to: Int?,
            criticalLow: String,
            criticalHigh: String,
        ) = TestVersionDetails.Range(
            sex,
            from,
            to,
            BigDecimal("12.0"),
            BigDecimal("15.5"),
            "Placeholder",
            BigDecimal(criticalLow),
            BigDecimal(criticalHigh),
        )
        val bySex =
            HAEMOGLOBIN.copy(
                ranges =
                    listOf(
                        range(RangeSex.FEMALE, CHILD_FROM, null, "7.0", "20.0"),
                        range(RangeSex.MALE, CHILD_FROM, null, "8.0", "21.0"),
                        range(RangeSex.ANY, 0, CHILD_FROM, "9.0", "24.0"),
                    ),
            )

        fun evaluated(
            value: String,
            age: Int = ADULT,
        ) = ResultRules.evaluate(value, bySex, PatientBasis(Sex.OTHER, age))

        evaluated("7.9").flag shouldBe Flag.CRITICAL_LOW
        evaluated("20.1").flag shouldBe Flag.CRITICAL_HIGH
        evaluated(">20").flag shouldBe Flag.CRITICAL_HIGH
        evaluated("8.0").let {
            it.flag shouldBe Flag.NO_RANGE
            it.range shouldBe RangeUsed(null, null, BigDecimal("8.0"), BigDecimal("20.0"))
        }
        evaluated("13.0").flag shouldBe Flag.NO_RANGE
        // The one range for the age applies to anyone, so it is used whole.
        evaluated("8.5", age = NEWBORN).flag shouldBe Flag.CRITICAL_LOW
        evaluated("13.0", age = NEWBORN).flag shouldBe Flag.NORMAL
        // With no range for the age, every range's critical limits count.
        val adultsOnly = bySex.copy(ranges = bySex.ranges.take(2))
        ResultRules.evaluate("7.5", adultsOnly, PatientBasis(Sex.FEMALE, NEWBORN)).flag shouldBe Flag.CRITICAL_LOW
        ResultRules.evaluate("13.0", adultsOnly, PatientBasis(Sex.FEMALE, NEWBORN)).flag shouldBe Flag.NO_RANGE
    }

    @Test
    @Verifies("REQ-RSLT-008")
    fun `a value of an answer list is kept as its answer and flagged by it, and an analyzer's other value is not in the list`() {
        ResultRules.evaluate(" positive ", RAPID_CARD, PatientBasis(Sex.FEMALE, ADULT)) shouldBe
            Evaluation("Positive", null, Flag.ABNORMAL, null)
        ResultRules.evaluate("NEGATIVE", RAPID_CARD, PatientBasis(Sex.FEMALE, ADULT)) shouldBe
            Evaluation("Negative", null, Flag.NORMAL, null)
        ResultRules.evaluate("Weak", RAPID_CARD, PatientBasis(Sex.FEMALE, ADULT)) shouldBe Evaluation("Weak", null, Flag.NOT_IN_LIST, null)
    }

    @Test
    @Verifies("REQ-RSLT-008")
    fun `staff enter one of the answers, or a narrative that keeps its lines`() {
        ResultRules.checkEntry(" negative ", null, replaces = false, RAPID_CARD) shouldBe ("negative" to null)
        shouldThrow<InvalidValue> { ResultRules.checkEntry("Weak", null, replaces = false, RAPID_CARD) }
            .fieldErrors
            .map { it.field to it.code } shouldContainExactly listOf("value" to "Answer")

        ResultRules.checkEntry(" Line one\r\nLine two ", null, replaces = false, FINDINGS) shouldBe ("Line one\nLine two" to null)
        ResultRules.checkEntry("x".repeat(ResultRules.MAX_NARRATIVE), null, replaces = false, FINDINGS).first.length shouldBe
            ResultRules.MAX_NARRATIVE
        shouldThrow<InvalidValue> { ResultRules.checkEntry("x".repeat(ResultRules.MAX_NARRATIVE + 1), null, replaces = false, FINDINGS) }
        shouldThrow<InvalidValue> { ResultRules.checkEntry("Line\u0007", null, replaces = false, FINDINGS) }
        shouldThrow<InvalidValue> { ResultRules.checkEntry("Line one\nLine two", null, replaces = false, BLOOD_GROUP) }
    }

    @Test
    fun `a test needs looking at on its own unless every value is normal and unflagged by the analyzer`() {
        val normal = revision(Flag.NORMAL)
        normal.needsReview shouldBe false
        revision(Flag.HIGH).needsReview shouldBe true
        revision(null).needsReview shouldBe true
        normal.copy(analyzer = analyzer("N")).needsReview shouldBe false
        normal.copy(analyzer = analyzer("")).needsReview shouldBe false
        normal.copy(analyzer = analyzer("A")).needsReview shouldBe true
    }

    @Test
    @Verifies("REQ-RSLT-032")
    fun `a parameter that can't be measured is reported in words, compared with nothing, and needs a reason to replace a value`() {
        val (evaluation, reason) = ResultRules.notMeasurable(NotMeasurable.PLATELETS_CLUMPED, " Smear read ", replaces = true, HAEMOGLOBIN)
        evaluation shouldBe Evaluation("Not measurable: platelets clumped", HAEMOGLOBIN.unit, Flag.NOT_MEASURABLE, null)
        reason shouldBe "Smear read"
        (evaluation.flag in Flag.UNREAD) shouldBe true
        shouldThrow<InvalidValue> { ResultRules.notMeasurable(NotMeasurable.CLOTTED, " ", replaces = true, HAEMOGLOBIN) }
            .fieldErrors
            .map { it.field } shouldBe listOf("reason")
        // Staff write what they need in a parameter of free text.
        val freeText = HAEMOGLOBIN.copy(unit = null, ranges = emptyList())
        shouldThrow<InvalidValue> { ResultRules.notMeasurable(NotMeasurable.CLOTTED, null, replaces = false, freeText) }
            .fieldErrors
            .map { it.code } shouldBe listOf("NotAllowed")
    }

    @Test
    @Verifies("REQ-RSLT-033")
    fun `the values withdrawn are no longer the parameter's, and the next one says what became of them`() {
        val withdrawn = revision(Flag.NORMAL).copy(withdrawal = Withdrawal("Tubes swapped", Instant.EPOCH, UserId(UUID.randomUUID())))
        val parameter = ParameterResult(UUID.randomUUID(), "HB", listOf(withdrawn))
        parameter.current shouldBe null
        parameter.reasonFor(null) shouldBe ParameterResult.AFTER_WITHDRAWAL
        val measured = parameter.copy(revisions = listOf(withdrawn, revision(Flag.NORMAL).copy(number = 2)))
        measured.current?.number shouldBe 2
        measured.reasonFor("Rerun") shouldBe "Rerun"
        measured.copy(revisions = emptyList()).reasonFor("Rerun") shouldBe null
        ResultRules.withdrawalReason(" Tubes swapped ") shouldBe "Tubes swapped"
        listOf("", "ab", "x".repeat(501), "a\u0007bc").forEach { shouldThrow<InvalidWithdrawal> { ResultRules.withdrawalReason(it) } }
    }

    private fun evaluate(
        value: String,
        sex: Sex = Sex.FEMALE,
        analyzerUnits: String? = null,
    ): Evaluation = ResultRules.evaluate(value, HAEMOGLOBIN, PatientBasis(sex, ADULT), analyzerUnits)

    @Test
    @Verifies("REQ-RSLT-038")
    fun `a value beyond what is possible is refused from staff, and an analyzer's is compared with nothing`() {
        val parameter =
            WITH_CRITICAL_LIMITS.copy(possible = TestVersionDetails.Possible(BigDecimal("1"), BigDecimal("30"), "Placeholder"))

        fun read(value: String) = ResultRules.evaluate(value, parameter, PatientBasis(Sex.FEMALE, ADULT))
        read("131").let {
            it.flag shouldBe Flag.IMPOSSIBLE
            it.reported shouldBe "131.0"
            it.flag?.critical shouldBe false
            it.flag?.unread shouldBe true
        }
        shouldThrow<InvalidValue> { ResultRules.checkPossible(read("131")) }.fieldErrors shouldContainExactly
            listOf(FieldError("value", "Impossible"))
        // The limits themselves are possible, once the value is rounded as it is reported.
        listOf("1", "30", "30.04", ">30").map { read(it).flag }.toSet() shouldBe setOf(Flag.CRITICAL_LOW, Flag.CRITICAL_HIGH)
        listOf("0.9", "30.1", "<0.5", ">31").map { read(it).flag }.toSet() shouldBe setOf(Flag.IMPOSSIBLE)
        ResultRules.checkPossible(read("30"))
        // A version without them checks nothing.
        ResultRules.evaluate("131", WITH_CRITICAL_LIMITS, PatientBasis(Sex.FEMALE, ADULT)).flag shouldBe Flag.CRITICAL_HIGH
    }

    private fun revision(flag: Flag?): Revision =
        Revision(
            1,
            "1",
            Evaluation(
                "1",
                if (flag ==
                    null
                ) {
                    null
                } else {
                    "g/dL"
                },
                flag,
                null,
            ),
            ValueSource.MANUAL,
            null,
            null,
            Instant.EPOCH,
            null,
        )

    private fun analyzer(flags: String): AnalyzerSource =
        AnalyzerSource(
            InstrumentResultId(UUID.randomUUID()),
            AnalyzerId(UUID.randomUUID()),
            "g/dL",
            flags,
        )

    private companion object {
        const val NEWBORN = 3
        const val CHILD_FROM = 28
        const val ADULT = 12_000

        val HAEMOGLOBIN =
            TestVersionDetails.Parameter(
                code = "HB",
                name = "Haemoglobin",
                unit = "g/dL",
                decimals = 1,
                ranges =
                    listOf(
                        TestVersionDetails.Range(RangeSex.ANY, 0, CHILD_FROM, BigDecimal("14"), BigDecimal("22"), "Placeholder"),
                        TestVersionDetails.Range(RangeSex.FEMALE, 6570, null, BigDecimal("12"), BigDecimal("15.5"), "Placeholder"),
                        TestVersionDetails.Range(RangeSex.MALE, 6570, null, BigDecimal("13"), BigDecimal("17"), "Placeholder"),
                    ),
            )

        val WITH_CRITICAL_LIMITS =
            HAEMOGLOBIN.copy(
                ranges =
                    listOf(
                        TestVersionDetails.Range(
                            RangeSex.ANY,
                            0,
                            null,
                            BigDecimal("12.0"),
                            BigDecimal("15.5"),
                            "Placeholder",
                            BigDecimal("7.0"),
                            BigDecimal("20.0"),
                        ),
                    ),
            )

        val ONE_SIDED =
            TestVersionDetails.Parameter(
                code = "CHOL",
                name = "Cholesterol",
                unit = "mg/dL",
                decimals = 0,
                ranges = listOf(TestVersionDetails.Range(RangeSex.ANY, 0, null, null, BigDecimal("200"), "Placeholder")),
            )

        val BLOOD_GROUP = TestVersionDetails.Parameter("ABO", "Blood group", null, null, emptyList())

        /** An invented rapid card's answers, and a smear's findings: test data, not clinical content. */
        val RAPID_CARD =
            TestVersionDetails.Parameter(
                "CARD",
                "Card",
                null,
                null,
                emptyList(),
                answers =
                    listOf(
                        TestVersionDetails.Answer("Positive", abnormal = true),
                        TestVersionDetails.Answer("Negative", abnormal = false),
                    ),
            )
        val FINDINGS = TestVersionDetails.Parameter("SMEAR", "Findings", null, null, emptyList(), narrative = true)
    }
}

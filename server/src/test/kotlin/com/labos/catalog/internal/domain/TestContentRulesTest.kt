package com.labos.catalog.internal.domain

import com.labos.catalog.Formula
import com.labos.catalog.Tube
import com.labos.testkit.Verifies
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.math.BigDecimal

/** The rules a version of a test meets before it is saved (REQ-CATL-004, REQ-CATL-005, ADR-037). */
internal class TestContentRulesTest {
    private val units = mapOf("HB" to "g/dL", "TLC" to "10*3/uL", "ABO" to null)

    @Test
    @Verifies("REQ-CATL-004", "REQ-CATL-005")
    fun `a valid version is kept as written, in capitals, trimmed, and with limits as given`() {
        val content =
            TestContentRules.check(
                form(
                    parameter("hb", "HB", 1, range("female", 0, null, "12.0", "15.5"), range("male", 0, null, "13", "17")),
                    parameter(" abo ", "abo", decimals = null),
                ),
                units,
            )

        content.name shouldBe "Complete blood count"
        content.tube shouldBe Tube.EDTA
        content.parameters.map { it.code } shouldContainExactly listOf("HB", "ABO")
        content.parameters.map { it.baseTest } shouldContainExactly listOf("HB", "ABO")
        content.parameters[0].ranges.map { it.low } shouldContainExactly listOf(BigDecimal("12"), BigDecimal("13"))
        content.parameters[0].ranges.map { it.high } shouldContainExactly listOf(BigDecimal("15.5"), BigDecimal("17"))
    }

    @Test
    @Verifies("REQ-CATL-005")
    fun `no two ranges of a parameter apply to one patient`() {
        // Female and male meet only through any; age bands meet when they overlap by a day.
        TestContentRules.check(
            form(parameter("HB", "HB", 1, range("female", 0, 6575, "11"), range("male", 0, 6575, "12"), range("any", 6575, null, "12"))),
            units,
        )

        errors(form(parameter("HB", "HB", 1, range("female", 0, 6575, "11"), range("any", 6574, null, "12")))) shouldContainExactly
            listOf("parameters[0].ranges[1]" to "Overlap")
        errors(form(parameter("HB", "HB", 1, range("male", 30, null, "12"), range("male", 0, 31, "10")))) shouldContainExactly
            listOf("parameters[0].ranges[1]" to "Overlap")
    }

    @Test
    @Verifies("REQ-CATL-005")
    fun `a range has a limit, low not above high, an age band that ends after it begins, and a source`() {
        val broken =
            parameter(
                "HB",
                "HB",
                1,
                range("any", 0, 365, low = null, high = null),
                range("any", 365, 365, "12", "10"),
                range("female", 400, null, "12.25", source = " "),
                range("other", 0, null, "1"),
            )

        errors(form(broken)) shouldContainExactly
            listOf(
                "parameters[0].ranges[0]" to "NoLimit",
                "parameters[0].ranges[1].ageToDays" to "NotAfterFrom",
                "parameters[0].ranges[1].high" to "BelowLow",
                "parameters[0].ranges[2].low" to "Decimals",
                "parameters[0].ranges[2].source" to "Required",
                "parameters[0].ranges[3].sex" to "Unknown",
            )
    }

    @Test
    @Verifies("REQ-CATL-004", "REQ-CATL-005")
    fun `each parameter is a known base test, with decimals and ranges only when it has a unit`() {
        val form =
            form(
                parameter("HB", "HB", decimals = null),
                parameter("ABO", "ABO", decimals = 1),
                parameter("RH", "ABO", decimals = null, range("any", 0, null, "1")),
                parameter("X", "NOPE", 1),
                parameter("hb", "TLC", 5),
                parameter("9", "TLC", 1),
            )

        errors(form) shouldContainExactly
            listOf(
                "parameters[0].decimals" to "Required",
                "parameters[1].decimals" to "NotAllowed",
                "parameters[2].ranges" to "NotAllowed",
                "parameters[3].baseTest" to "Unknown",
                "parameters[4].decimals" to "Range",
                "parameters[5].code" to "Format",
                "parameters[4].code" to "Duplicate",
            )
    }

    @Test
    @Verifies("REQ-CATL-004")
    fun `a version has a name, a known department and tube, turnaround times and parameters`() {
        val form = form().copy(name = " ", department = "radiology", tube = "bottle", routineHours = 0, urgentHours = 800)

        errors(form) shouldContainExactly
            listOf(
                "name" to "Required",
                "department" to "Unknown",
                "tube" to "Unknown",
                "turnaroundHours.routine" to "Range",
                "turnaroundHours.urgent" to "Range",
                "parameters" to "Size",
            )
        errors(form(parameter("HB", "HB", 1)).copy(routineHours = 4, urgentHours = 6)) shouldContainExactly
            listOf("turnaroundHours.urgent" to "AboveRoutine")
    }

    @Test
    @Verifies("REQ-CATL-008")
    fun `a parameter without a unit has an answer list of 2 to 20 answers, each once, or is a narrative`() {
        val content =
            TestContentRules.check(
                form(
                    parameter("CARD", "ABO", null).copy(answers = listOf(AnswerForm(" Positive ", true), AnswerForm("Negative", false))),
                    parameter("NOTES", "ABO", null).copy(narrative = true),
                ),
                units,
            )

        content.parameters[0].answers shouldContainExactly listOf(Answer("Positive", true), Answer("Negative", false))
        content.parameters[1].narrative shouldBe true
        errors(
            form(
                parameter("A", "ABO", null).copy(answers = listOf(AnswerForm("Positive", true))),
                parameter("B", "ABO", null).copy(answers = listOf(AnswerForm("Positive", true), AnswerForm("POSITIVE", false))),
                parameter("C", "HB", 1).copy(answers = listOf(AnswerForm("Low", true), AnswerForm("High", true))),
                parameter("D", "HB", 1).copy(narrative = true),
                parameter("E", "ABO", null).copy(answers = listOf(AnswerForm("Yes", true), AnswerForm(" ", false)), narrative = true),
                parameter("F", "ABO", null).copy(answers = List(21) { AnswerForm("Answer $it", false) }),
            ),
        ) shouldContainExactly
            listOf(
                "parameters[0].answers" to "Size",
                "parameters[1].answers[1].label" to "Duplicate",
                "parameters[2].answers" to "NotAllowed",
                "parameters[3].narrative" to "NotAllowed",
                "parameters[4].answers[1].label" to "Required",
                "parameters[4].narrative" to "NotAllowed",
                "parameters[5].answers" to "Size",
            )
    }

    @Test
    @Verifies("REQ-CATL-009")
    fun `a range's critical low is at most its low limit and its critical high at least its high, to the parameter's decimals`() {
        val critical = range("any", 0, null, "12", "15.5").copy(criticalLow = BigDecimal("7.0"), criticalHigh = BigDecimal("20"))

        TestContentRules.check(form(parameter("HB", "HB", 1, critical)), units).parameters.single().ranges.single().let {
            it.criticalLow shouldBe BigDecimal("7.0").stripTrailingZeros()
            it.criticalHigh shouldBe BigDecimal("20").stripTrailingZeros()
        }
        errors(
            form(
                parameter("HB", "HB", 1, range("any", 0, null, "12", "15.5").copy(criticalLow = BigDecimal("12.5"))),
                parameter("TLC", "TLC", 1, range("any", 0, null, "4", "11").copy(criticalHigh = BigDecimal("10.95"))),
                parameter("X", "TLC", 1, range("any", 0, null, null, "11").copy(criticalLow = BigDecimal("12"))),
            ),
        ) shouldContainExactly
            listOf(
                "parameters[0].ranges[0].criticalLow" to "AboveLow",
                "parameters[1].ranges[0].criticalHigh" to "Decimals",
                "parameters[1].ranges[0].criticalHigh" to "BelowHigh",
                "parameters[2].ranges[0].criticalLow" to "AboveLow",
            )
    }

    @Test
    @Verifies("REQ-CATL-010")
    fun `a delta rule is only for a parameter with a unit, with a change, a percent or both, within 1 to 365 days, and a source`() {
        val rule = DeltaForm(BigDecimal("2.0"), 25, 30, " The lab's own review ")

        TestContentRules.check(form(parameter("HB", "HB", 1).copy(delta = rule)), units).parameters.single().delta shouldBe
            DeltaRule(BigDecimal("2"), 25, 30, "The lab's own review")
        errors(
            form(
                parameter("HB", "HB", 1).copy(delta = DeltaForm(null, null, 0, "")),
                parameter("TLC", "TLC", 1).copy(delta = DeltaForm(BigDecimal("0.05"), 0, 366, "Placeholder")),
                parameter("X", "TLC", 1).copy(delta = DeltaForm(BigDecimal("-1"), 1001, 30, "Placeholder")),
                parameter("ABO", "ABO", null).copy(delta = rule),
            ),
        ) shouldContainExactly
            listOf(
                "parameters[0].delta" to "NoLimit",
                "parameters[0].delta.withinDays" to "Range",
                "parameters[0].delta.source" to "Required",
                "parameters[1].delta.maxChange" to "Decimals",
                "parameters[1].delta.maxPercent" to "Range",
                "parameters[1].delta.withinDays" to "Range",
                "parameters[2].delta.maxChange" to "Range",
                "parameters[2].delta.maxPercent" to "Range",
                "parameters[3].delta" to "NotAllowed",
            )
    }

    @Test
    @Verifies("REQ-CATL-011")
    fun `a calculated parameter has a unit, a formula on other measured parameters of its version, and a source`() {
        val ratio = CalculationForm("{HB} / {TLC}", "Placeholder")

        TestContentRules
            .check(form(parameter("HB", "HB", 1), parameter("TLC", "TLC", 1), parameter("R", "HB", 2).copy(calculation = ratio)), units)
            .parameters
            .last()
            .calculation shouldBe CalculationRule(Formula.parse("{HB} / {TLC}"), "Placeholder")
        errors(
            form(
                parameter("HB", "HB", 1).copy(calculation = CalculationForm(" ", "")),
                parameter("TLC", "TLC", 1).copy(calculation = CalculationForm("{HB} ^ 2", "Placeholder")),
                parameter("ABO", "ABO", null).copy(calculation = ratio),
            ),
        ) shouldContainExactly
            listOf(
                "parameters[0].calculation.formula" to "Required",
                "parameters[0].calculation.source" to "Required",
                "parameters[1].calculation.formula" to "Format",
                "parameters[2].calculation" to "NotAllowed",
            )
        errors(
            form(
                parameter("HB", "HB", 1),
                parameter("ABO", "ABO", null),
                parameter("A", "HB", 1).copy(calculation = CalculationForm("{HB} * 2", "Placeholder")),
                parameter("B", "HB", 1).copy(calculation = CalculationForm("{A} + {HB}", "Placeholder")),
                parameter("C", "HB", 1).copy(calculation = CalculationForm("{C} + 1", "Placeholder")),
                parameter("D", "HB", 1).copy(calculation = CalculationForm("{ABO} + {NOPE}", "Placeholder")),
            ),
        ) shouldContainExactly
            listOf(
                "parameters[3].calculation.formula" to "Inputs",
                "parameters[4].calculation.formula" to "Inputs",
                "parameters[5].calculation.formula" to "Inputs",
            )
    }

    @Test
    @Verifies("REQ-CATL-004")
    fun `a test code is in capitals, and nothing else is one`() {
        LabTest.code(" cbc-2 ") shouldBe "CBC-2"
        shouldThrow<InvalidTest> { LabTest.code("-CBC") }
        shouldThrow<InvalidTest> { LabTest.code("A".repeat(LabTest.MAX_CODE + 1)) }
    }

    private fun errors(form: TestContentForm): List<Pair<String, String>> =
        shouldThrow<InvalidTest> { TestContentRules.check(form, units) }.fieldErrors.map { it.field to it.code }

    private fun form(vararg parameters: ParameterForm) =
        TestContentForm(
            name = " Complete blood count ",
            department = "haematology",
            method = "Automated cell counter",
            tube = "edta",
            routineHours = 6,
            urgentHours = 2,
            preparation = null,
            parameters = parameters.toList(),
        )

    private fun parameter(
        code: String,
        baseTest: String,
        decimals: Int?,
        vararg ranges: RangeForm,
    ) = ParameterForm(code, "Parameter $code", baseTest, decimals, ranges.toList())

    private fun range(
        sex: String,
        from: Int,
        to: Int?,
        low: String? = null,
        high: String? = null,
        source: String = "Kit insert",
    ) = RangeForm(sex, from, to, low?.let(::BigDecimal), high?.let(::BigDecimal), source)
}

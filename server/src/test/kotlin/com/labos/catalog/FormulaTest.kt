package com.labos.catalog

import com.labos.testkit.Verifies
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.math.RoundingMode

/** Formulas are test data here: invented, and no clinical content. */
internal class FormulaTest {
    private val adult = FormulaPatient(RangeSex.FEMALE, ageYears = 40)

    @Test
    @Verifies("REQ-CATL-011")
    fun `a formula is arithmetic on codes in braces, worked out exactly with the usual precedence`() {
        val formula = Formula.parse(" {tc} - {HDL} - {Tg-2} / 5 ")
        formula.text shouldBe "{TC} - {HDL} - {TG-2} / 5"
        formula.inputs shouldBe setOf("TC", "HDL", "TG-2")
        formula.evaluate(
            mapOf("TC" to BigDecimal("200"), "HDL" to BigDecimal("50"), "TG-2" to BigDecimal("150")),
            adult,
        )?.toPlainString() shouldBe
            "120"
        Formula.parse("({A} + {B}) * 2").evaluate(mapOf("A" to BigDecimal("1.5"), "B" to BigDecimal("2")), adult)?.toPlainString() shouldBe
            "7"
        Formula.parse("-{A} * -2").evaluate(mapOf("A" to BigDecimal("3")), adult)?.toPlainString() shouldBe "6"
        Formula.parse("{A} / {B}").evaluate(mapOf("A" to BigDecimal("1"), "B" to BigDecimal("3")), adult)?.toPlainString() shouldBe
            "0.3333333333333333"
        Formula.parse("{A}/{B}") shouldBe Formula.parse("{a}/{b}")
    }

    @Test
    @Verifies("REQ-CATL-011")
    fun `a formula has no value without every input, nor for a division by 0`() {
        val formula = Formula.parse("{A} / ({B} - 2)")
        formula.evaluate(mapOf("A" to BigDecimal.ONE), adult) shouldBe null
        formula.evaluate(mapOf("A" to BigDecimal.ONE, "B" to BigDecimal("2.0")), adult) shouldBe null
    }

    @Test
    @Verifies("REQ-CATL-021")
    fun `a formula takes powers, the smaller or larger, and the patient's age and sex`() {
        val man = FormulaPatient(RangeSex.MALE, ageYears = 50)
        val values = mapOf("A" to BigDecimal("4"))

        fun result(
            text: String,
            patient: FormulaPatient = adult,
        ) = Formula.parse(text).evaluate(values, patient)?.toPlainString()

        result("{A} ^ 2") shouldBe "16"
        result("-{A} ^ 2") shouldBe "-16"
        result("2 ^ 3 ^ 2") shouldBe "512"
        result("{A} ^ -0.5") shouldBe "0.5"
        result("min({A}, 3) + max({A}, 7)") shouldBe "10"
        result("sex(1.5, 2) * AGE") shouldBe "60"
        result("sex(1.5, 2) * age", man) shouldBe "100"
        // The shape of a published kidney formula, with invented numbers.
        val shaped = "agefrom(18, 100 * min({A} / sex(2, 5), 1) ^ -0.5 * max({A} / sex(2, 5), 1) ^ -1.5 * 0.99 ^ age * sex(1.1, 1))"
        BigDecimal(result(shaped)).setScale(4, RoundingMode.HALF_UP).toPlainString() shouldBe "26.0169"
        BigDecimal(result(shaped, man)).setScale(4, RoundingMode.HALF_UP).toPlainString() shouldBe "67.6417"
        Formula.parse(shaped).usesPatient shouldBe true
        Formula.parse("{A} ^ 2").usesPatient shouldBe false
        Formula.parse("SEX(1, 2)") shouldBe Formula.parse("sex(1, 2)")
    }

    @Test
    @Verifies("REQ-CATL-021")
    fun `a formula gives nothing for a patient it isn't for, nor where there is no real number`() {
        val values = mapOf("A" to BigDecimal("4"))
        val adults = Formula.parse("agefrom(18, {A})")
        adults.evaluate(values, FormulaPatient(RangeSex.MALE, ageYears = 17)) shouldBe null
        adults.evaluate(values, FormulaPatient(RangeSex.MALE, ageYears = 18, youngestYears = 17)) shouldBe null
        adults.evaluate(values, FormulaPatient(RangeSex.MALE, ageYears = 18))?.toPlainString() shouldBe "4"
        Formula.parse("sex(1, 2) * {A}").evaluate(values, FormulaPatient(sex = null, ageYears = 40)) shouldBe null
        listOf("(-{A}) ^ 0.5", "0 ^ -1", "(({A} ^ 99) ^ 99) ^ 99", "{A} ^ 99999").forEach {
            Formula.parse(it).evaluate(values, adult) shouldBe
                null
        }
    }

    @Test
    @Verifies("REQ-CATL-011")
    fun `anything but numbers, codes in braces, the operators, brackets and known words is refused`() {
        listOf(
            "",
            "TC - HDL",
            "{TC} ^",
            "years * 2",
            "sex({A})",
            "min({A}, 1",
            "agefrom({A}, 1)",
            "agefrom(1.5, {A})",
            "age(2)",
            "{TC} +",
            "({TC}",
            "{TC})",
            "{1TC}",
            "{}",
            "{TC",
            "Math.sqrt({TC})",
            "{TC} {HDL}",
            "1e3",
            "(".repeat(30) + "{A}" + ")".repeat(30),
            "{A} + " + "1 + ".repeat(60) + "1",
        ).forEach { text -> shouldThrow<InvalidFormula> { Formula.parse(text) } }
    }
}

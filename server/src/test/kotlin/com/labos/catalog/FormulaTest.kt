package com.labos.catalog

import com.labos.testkit.Verifies
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.math.BigDecimal

/** Formulas are test data here: invented, and no clinical content. */
internal class FormulaTest {
    @Test
    @Verifies("REQ-CATL-011")
    fun `a formula is arithmetic on codes in braces, worked out exactly with the usual precedence`() {
        val formula = Formula.parse(" {tc} - {HDL} - {Tg-2} / 5 ")
        formula.text shouldBe "{TC} - {HDL} - {TG-2} / 5"
        formula.inputs shouldBe setOf("TC", "HDL", "TG-2")
        formula.evaluate(mapOf("TC" to BigDecimal("200"), "HDL" to BigDecimal("50"), "TG-2" to BigDecimal("150")))?.toPlainString() shouldBe
            "120"
        Formula.parse("({A} + {B}) * 2").evaluate(mapOf("A" to BigDecimal("1.5"), "B" to BigDecimal("2")))?.toPlainString() shouldBe "7"
        Formula.parse("-{A} * -2").evaluate(mapOf("A" to BigDecimal("3")))?.toPlainString() shouldBe "6"
        Formula.parse("{A} / {B}").evaluate(mapOf("A" to BigDecimal("1"), "B" to BigDecimal("3")))?.toPlainString() shouldBe
            "0.3333333333333333"
        Formula.parse("{A}/{B}") shouldBe Formula.parse("{a}/{b}")
    }

    @Test
    @Verifies("REQ-CATL-011")
    fun `a formula has no value without every input, nor for a division by 0`() {
        val formula = Formula.parse("{A} / ({B} - 2)")
        formula.evaluate(mapOf("A" to BigDecimal.ONE)) shouldBe null
        formula.evaluate(mapOf("A" to BigDecimal.ONE, "B" to BigDecimal("2.0"))) shouldBe null
    }

    @Test
    @Verifies("REQ-CATL-011")
    fun `anything but numbers, codes in braces, the four operators and brackets is refused`() {
        listOf(
            "",
            "TC - HDL",
            "{TC} ^ 2",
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

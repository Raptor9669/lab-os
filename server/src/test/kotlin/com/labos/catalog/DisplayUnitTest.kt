package com.labos.catalog

import com.labos.testkit.Verifies
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.math.BigDecimal

/** The units Indian reports print counts in (ADR-114): 1 cumm is 1 µL, and 1 lakh is 100,000. */
@Verifies("REQ-CATL-016")
class DisplayUnitTest {
    @Test
    fun `a count is shown exactly, never rounded, with its digits grouped as India groups them`() {
        DisplayUnit.LAKHS_PER_CUMM.shown("250") shouldBe "2.50"
        DisplayUnit.LAKHS_PER_CUMM.shown("7") shouldBe "0.07"
        DisplayUnit.LAKHS_PER_CUMM.shown("1050.5") shouldBe "10.505"
        DisplayUnit.CELLS_PER_CUMM.shown("7.50") shouldBe "7,500"
        DisplayUnit.CELLS_PER_CUMM.shown("0.05") shouldBe "50"
        DisplayUnit.CELLS_PER_CUMM.shown("150") shouldBe "1,50,000"
        DisplayUnit.CELLS_PER_CUMM.shown("12345.6789") shouldBe "1,23,45,678.9"
        DisplayUnit.MILLIONS_PER_CUMM.shown("4.52") shouldBe "4.52"
        DisplayUnit.CELLS_PER_CUMM.shown(BigDecimal("4.00")) shouldBe "4,000"
    }

    @Test
    fun `a limit sign stays before the value`() {
        DisplayUnit.CELLS_PER_CUMM.shown("<0.1") shouldBe "<100"
        DisplayUnit.LAKHS_PER_CUMM.shown(">= 1000") shouldBe ">= 10.00"
    }

    @Test
    fun `a unit covers only values in a unit it is another way to write`() {
        DisplayUnit.of("10*3/uL") shouldContainExactly listOf(DisplayUnit.LAKHS_PER_CUMM, DisplayUnit.CELLS_PER_CUMM)
        DisplayUnit.of("10*12/L") shouldContainExactly listOf(DisplayUnit.MILLIONS_PER_CUMM)
        DisplayUnit.of("g/dL").shouldBeEmpty()
        DisplayUnit.of(null).shouldBeEmpty()
        DisplayUnit.LAKHS_PER_CUMM.covers("10*3/uL", listOf("250", ">1000")) shouldBe true
        DisplayUnit.LAKHS_PER_CUMM.covers("10*3/uL", listOf("250", "clumped")) shouldBe false
        DisplayUnit.LAKHS_PER_CUMM.covers("g/dL", listOf("250")) shouldBe false
    }
}

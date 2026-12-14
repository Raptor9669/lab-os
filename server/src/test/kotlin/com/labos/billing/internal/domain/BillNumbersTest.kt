package com.labos.billing.internal.domain

import com.labos.testkit.Verifies
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import org.junit.jupiter.api.Test
import java.time.LocalDate

/** Bill numbers per site per financial year, within 16 characters (guide §6.4, ADR-040). */
internal class BillNumbersTest {
    @Test
    @Verifies("REQ-BILL-001")
    fun `the financial year runs from April to March, and is written as its two years`() {
        FinancialYear.of(LocalDate.of(2027, 3, 31)) shouldBe FinancialYear(2026)
        FinancialYear.of(LocalDate.of(2027, 4, 1)) shouldBe FinancialYear(2027)
        FinancialYear.of(LocalDate.of(2026, 12, 14)).code shouldBe "2627"
        FinancialYear(2099).code shouldBe "9900"
        FinancialYear(2009).code shouldBe "0910"
    }

    @Test
    @Verifies("REQ-BILL-001")
    fun `a bill number is the prefix, the year and six digits, never more than 16 characters`() {
        val longest = BillNumbers.of(BillPrefix.parse("GGN1")!!, FinancialYear(2026), BillNumbers.MAX_SEQUENCE)
        longest shouldBe "GGN1/2627/999999"
        longest.length shouldBe 16
        BillNumbers.of(BillPrefix.parse("G")!!, FinancialYear(2026), 123) shouldBe "G/2627/000123"
        shouldThrow<IllegalArgumentException> { BillNumbers.of(BillPrefix.parse("G")!!, FinancialYear(2026), BillNumbers.MAX_SEQUENCE + 1) }
        shouldThrow<IllegalArgumentException> { BillNumbers.of(BillPrefix.parse("G")!!, FinancialYear(2026), 0) }
    }

    @Test
    @Verifies("REQ-BILL-005")
    fun `a prefix is a letter and up to three letters or digits, and a site's code is one when it fits`() {
        BillPrefix.parse(" ggn1 ")?.value shouldBe "GGN1"
        listOf("", "1GN", "GGN12", "G-1", "Ä").forEach { BillPrefix.parse(it) shouldBe null }
        BillPrefix.ofSiteCode("MAIN") shouldNotBe null
        BillPrefix.ofSiteCode("KOTHR1") shouldBe null
    }
}

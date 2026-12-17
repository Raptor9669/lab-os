package com.labos.billing.internal.domain

import com.labos.billing.DiscountId
import com.labos.orders.VisitId
import com.labos.platform.FieldError
import com.labos.platform.Paise
import com.labos.platform.SiteId
import com.labos.platform.UserId
import com.labos.testkit.Verifies
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.time.Instant
import java.util.UUID

/** How a discount is worked out and checked against a limit (ADR-053). */
internal class DiscountTermsTest {
    @Test
    @Verifies("REQ-BILL-008")
    fun `a percent is rounded down to the paisa, so the discount is never more than asked`() {
        DiscountTerms.checked(DiscountForm(15, null, " Staff family "), Paise(60_050)) shouldBe (Paise(9_007) to "Staff family")
        DiscountTerms.checked(DiscountForm(100, null, "Camp"), Paise(60_050)) shouldBe (Paise(60_050) to "Camp")
        DiscountTerms.checked(DiscountForm(null, Paise(1), "Round off"), Paise(60_050)) shouldBe (Paise(1) to "Round off")
    }

    @Test
    @Verifies("REQ-BILL-008")
    fun `a discount that comes to nothing, or to more than the total, is refused`() {
        refused(DiscountForm(1, null, "Tiny"), Paise(50)) shouldBe listOf(FieldError("percent", "TooSmall"))
        refused(DiscountForm(null, Paise(60_051), "Too much"), Paise(60_050)) shouldBe listOf(FieldError("amountPaise", "MoreThanTotal"))
        refused(DiscountForm(null, null, ""), Paise(60_050)) shouldBe
            listOf(FieldError("percent", "Required"), FieldError("reason", "Required"))
        refused(DiscountForm(5, null, "x".repeat(201)), Paise(60_050)) shouldBe listOf(FieldError("reason", "TooLong"))
    }

    @Test
    @Verifies("REQ-BILL-008")
    fun `a limit covers a discount up to its percent of the total, and no further`() {
        val discount = discount(amount = Paise(6_005), subtotal = Paise(60_050))
        discount.within(10) shouldBe true
        discount.within(9) shouldBe false
        discount(amount = Paise(6_006), subtotal = Paise(60_050)).within(10) shouldBe false
        discount(amount = Paise(60_050), subtotal = Paise(60_050)).within(100) shouldBe true
        discount.within(0) shouldBe false
    }

    private fun refused(
        form: DiscountForm,
        subtotal: Paise,
    ): List<FieldError> = shouldThrow<InvalidDiscount> { DiscountTerms.checked(form, subtotal) }.fieldErrors

    private fun discount(
        amount: Paise,
        subtotal: Paise,
    ): Discount =
        Discount(
            id = DiscountId(UUID.randomUUID()),
            visitId = VisitId(UUID.randomUUID()),
            visitNumber = "MAIN-261217-0001",
            siteId = SiteId(UUID.randomUUID()),
            subtotal = subtotal,
            percent = null,
            amount = amount,
            reason = "Senior citizen",
            status = DiscountStatus.PENDING,
            requestedAt = Instant.parse("2026-12-17T10:00:00Z"),
            requestedBy = UserId(UUID.randomUUID()),
        )
}

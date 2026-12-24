package com.labos.billing.internal.domain

import com.labos.billing.AdvanceId
import com.labos.billing.BillId
import com.labos.billing.PaymentId
import com.labos.platform.FieldError
import com.labos.platform.Paise
import com.labos.testkit.Verifies
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.util.UUID

/** How a refund is checked and numbered (ADR-055). */
internal class RefundTermsTest {
    private val bill = BillId(UUID.randomUUID())
    private val advance = AdvanceId(UUID.randomUUID())

    @Test
    @Verifies("REQ-BILL-012")
    fun `a refund receipt is numbered per site and year within 16 characters`() {
        val number = RefundTerms.number(BillPrefix.stored("GGN1"), FinancialYear(2026), 42)
        number shouldBe "GGN1/2627/R00042"
        (number.length <= 16) shouldBe true
        RefundTerms.number(BillPrefix.stored("GGN1"), FinancialYear(2026), RefundTerms.MAX_SEQUENCE) shouldBe "GGN1/2627/R99999"
        shouldThrow<IllegalArgumentException> { RefundTerms.number(BillPrefix.stored("GGN1"), FinancialYear(2026), 0) }
    }

    @Test
    @Verifies("REQ-BILL-012")
    fun `a refund names one bill or advance, an amount unless it cancels, a method, and a reason`() {
        errors(RefundForm(bill, null, RefundKind.REFUND, Paise(100), PaymentMethod.CASH, "Test not done")) shouldBe emptyList()
        errors(RefundForm(bill, null, RefundKind.CANCELLATION, null, null, "Called off")) shouldBe emptyList()
        errors(RefundForm(null, null, RefundKind.REFUND, Paise(1), PaymentMethod.CASH, "x")) shouldBe
            listOf(FieldError("billId", "Required"))
        errors(RefundForm(bill, advance, RefundKind.REFUND, Paise(1), PaymentMethod.CASH, "x")) shouldBe
            listOf(FieldError("advanceId", "NotAllowed"))
        errors(RefundForm(null, advance, RefundKind.CANCELLATION, null, null, "x")) shouldBe listOf(FieldError("kind", "NotAllowed"))
        errors(RefundForm(bill, null, RefundKind.CANCELLATION, Paise(1), null, "x")) shouldBe
            listOf(FieldError("amountPaise", "NotAllowed"))
        errors(RefundForm(bill, null, RefundKind.REFUND, null, PaymentMethod.CASH, "x")) shouldBe
            listOf(FieldError("amountPaise", "Required"))
        errors(RefundForm(bill, null, RefundKind.REFUND, Paise.ZERO, PaymentMethod.CASH, "x")) shouldBe
            listOf(FieldError("amountPaise", "Size"))
        errors(RefundForm(bill, null, RefundKind.REFUND, Paise(1), null, "x")) shouldBe listOf(FieldError("method", "Required"))
        errors(RefundForm(bill, null, RefundKind.CANCELLATION, null, null, "")) shouldBe listOf(FieldError("reason", "Required"))
        errors(RefundForm(bill, null, RefundKind.CANCELLATION, null, null, "x".repeat(201))) shouldBe listOf(FieldError("reason", "Size"))
    }

    @Test
    @Verifies("REQ-BILL-023")
    fun `a reversal names its payment and nothing else, a credit an amount, and a bill to be billed again neither`() {
        val payment = PaymentId(UUID.randomUUID())
        errors(RefundForm(bill, null, RefundKind.REVERSAL, null, null, "Typed wrong", payment)) shouldBe emptyList()
        errors(RefundForm(bill, null, RefundKind.REVERSAL, Paise(1), PaymentMethod.CASH, "x")) shouldBe
            listOf(FieldError("paymentId", "Required"), FieldError("amountPaise", "NotAllowed"), FieldError("method", "NotAllowed"))
        errors(RefundForm(bill, null, RefundKind.CREDIT, Paise(100), null, "Test not done")) shouldBe emptyList()
        errors(RefundForm(bill, null, RefundKind.CREDIT, null, null, "x", payment)) shouldBe
            listOf(FieldError("paymentId", "NotAllowed"), FieldError("amountPaise", "Required"))
        errors(RefundForm(bill, null, RefundKind.REBILL, null, null, "Wrong rate card")) shouldBe emptyList()
        errors(RefundForm(bill, null, RefundKind.REBILL, Paise(1), null, "x")) shouldBe listOf(FieldError("amountPaise", "NotAllowed"))
    }

    private fun errors(form: RefundForm): List<FieldError> = RefundTerms.errors(form, form.reason)
}

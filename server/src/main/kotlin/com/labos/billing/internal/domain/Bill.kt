package com.labos.billing.internal.domain

import com.labos.billing.AdvanceId
import com.labos.billing.BillId
import com.labos.billing.DiscountId
import com.labos.billing.PaymentId
import com.labos.identity.PatientId
import com.labos.orders.VisitId
import com.labos.platform.Paise
import com.labos.platform.SiteId
import com.labos.platform.UserId
import com.labos.platform.total
import com.labos.pricing.RateCardKind
import java.time.Instant

/** The rate card a bill's visit was priced on, copied when the bill was issued (ADR-051). */
internal data class BillRateCard(
    val kind: RateCardKind,
    val name: String,
    val referenceLabel: String?,
    val reference: String?,
) {
    override fun toString(): String = "BillRateCard($kind)"
}

/** A visit's Bill of Supply, as it was issued; it never changes (ADR-040). */
internal data class Bill(
    val id: BillId,
    val siteId: SiteId,
    val number: String,
    val financialYear: FinancialYear,
    val visitId: VisitId,
    val visitNumber: String,
    /** The patient as the visit recorded them. */
    val patientId: PatientId,
    val patientNumber: String,
    val patientName: String,
    val lines: List<BillLine>,
    val issuedAt: Instant,
    val issuedBy: UserId?,
    /** The rate card the visit was priced on; null at the walk-in rate. */
    val rateCard: BillRateCard? = null,
    /** The visit's packages, by line, each at its price (ADR-052). */
    val packages: List<BillPackage> = emptyList(),
    /** The visit's approved discount (ADR-053). */
    val discount: BillDiscount? = null,
) {
    /** The tests' and packages' prices together, so the price shown is the price billed (plan §4.5). */
    val subtotal: Paise get() = (lines.mapNotNull { it.amount } + packages.map { it.amount }).total()

    /** The subtotal less the discount. */
    val total: Paise get() = subtotal - (discount?.amount ?: Paise.ZERO)

    override fun toString(): String = "Bill($number)"
}

/** One of the visit's tests at the price it was ordered at, or in the package whose price covers it. */
internal data class BillLine(
    val line: Int,
    val testCode: String,
    val testName: String,
    /** Null for a test of a package. */
    val amount: Paise?,
    /** The line of the bill's package the test is in; null for a test ordered on its own. */
    val packageLine: Int? = null,
)

/** The visit's approved discount, as the bill copied it (ADR-053). */
internal data class BillDiscount(
    val id: DiscountId,
    val amount: Paise,
    val reason: String,
)

/** One of the visit's packages at the price it was ordered at (ADR-052). */
internal data class BillPackage(
    val line: Int,
    val code: String,
    val name: String,
    val amount: Paise,
)

internal enum class PaymentMethod(
    val code: String,
) {
    /** Cash at the desk, capped by law (plan §4.5). */
    CASH("cash"),

    /** UPI to the lab's own QR, recorded by hand with its reference (guide §12.5). */
    UPI("upi"),

    /** UPI to a QR for the exact amount, through the lab's own gateway, which confirmed it (ADR-062). */
    UPI_GATEWAY("upi-gateway"),

    /** Part of one of the patient's advances; no money changes hands (ADR-054). */
    ADVANCE("advance"),
    ;

    companion object {
        fun fromCode(code: String): PaymentMethod = entries.first { it.code == code }
    }
}

/** Money taken against a bill; it never changes. */
internal data class Payment(
    val id: PaymentId,
    val billId: BillId,
    val patientId: PatientId,
    val method: PaymentMethod,
    val amount: Paise,
    /** The UPI reference, in capitals, as the desk copied it or the gateway confirmed it; null for cash and advances. */
    val reference: String?,
    val receivedAt: Instant,
    val receivedBy: UserId?,
    /** The advance it came from; null unless its method is [PaymentMethod.ADVANCE]. */
    val advanceId: AdvanceId? = null,
)

/** A payment as the desk enters it. */
internal data class PaymentForm(
    val method: PaymentMethod,
    val amount: Paise,
    val reference: String?,
    val advanceId: AdvanceId? = null,
)

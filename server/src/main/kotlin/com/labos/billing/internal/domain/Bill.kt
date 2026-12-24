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
import com.labos.pricing.RateCardClient
import com.labos.pricing.RateCardId
import com.labos.pricing.RateCardKind
import java.time.Instant
import java.util.UUID

/** The rate card a bill's visit was priced on, copied when the bill was issued (ADR-051). */
internal data class BillRateCard(
    val kind: RateCardKind,
    val name: String,
    val referenceLabel: String?,
    val reference: String?,
    /** Whom the bill is made out to; null when it names the patient only (ADR-153). */
    val client: RateCardClient? = null,
    /** Null on a bill issued before bills kept it (ADR-156). */
    val id: RateCardId? = null,
) {
    override fun toString(): String = "BillRateCard($kind)"
}

/**
 * Who supplied what a bill charges, and what it says of them, copied when the bill was issued (ADR-135).
 * What the lab hasn't entered is null, and isn't printed.
 */
internal data class BillSupplier(
    val legalName: String,
    val address: String? = null,
    val gstin: String? = null,
    /** The registration the site's rule-pack puts on bills (ADR-045). */
    val registration: BillRegistration? = null,
    val wording: BillWording = BillWording(),
)

/** A registration as documents print it: the law's own label, and the site's number. */
internal data class BillRegistration(
    val label: String,
    val number: String,
)

/** What a site's bills say besides, on the advice of the lab's chartered accountant (ADR-135). */
internal data class BillWording(
    /** The Services Accounting Code of what the bill charges. */
    val sacCode: String? = null,
    /** Printed at the bill's foot, such as who signs it. */
    val statement: String? = null,
)

/**
 * A visit's Bill of Supply, as it was issued; it never changes (ADR-040). Tests added to the visit
 * after its first bill are on a supplementary one (ADR-112).
 */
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
    /** Its place among the visit's bills, from 1. */
    val visitBill: Int = 1,
    /** Null on a bill issued before bills copied it, which named only the lab. */
    val supplier: BillSupplier? = null,
    /** The cancelled bill it was issued in place of (ADR-139); null for any other. */
    val replaces: NumberedBill? = null,
) {
    /** Whether it bills tests added after the visit's first bill (ADR-112). */
    val supplementary: Boolean get() = visitBill > 1 && replaces == null

    /** The tests' and packages' prices together, so the price shown is the price billed (plan §4.5). */
    val subtotal: Paise get() = (lines.mapNotNull { it.amount } + packages.map { it.amount }).total()

    /** The subtotal less the discount. */
    val total: Paise get() = subtotal - (discount?.amount ?: Paise.ZERO)

    override fun toString(): String = "Bill($number)"
}

/** A bill cancelled to be billed again, as the bill in its place, or the advance that keeps its money, names it (ADR-139). */
internal data class NumberedBill(
    /** Null once the cancelled bill's own time to be kept is over. */
    val id: BillId?,
    val number: String,
)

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
    /** The reference the desk copies for it, in capitals; null when the desk gives none. */
    val deskReference: Regex? = null,
) {
    /** Cash at the desk, capped by law (plan §4.5). */
    CASH("cash"),

    /** UPI to the lab's own QR, recorded by hand with its reference (guide §12.5). */
    UPI("upi", Regex("^[A-Z0-9]{6,35}$")),

    /** UPI to a QR for the exact amount, through the lab's own gateway, which confirmed it (ADR-062). */
    UPI_GATEWAY("upi-gateway"),

    /** A card on the lab's own machine, with the 12-digit RRN of its charge slip, never the card's number (ADR-120). */
    CARD("card", Regex("^[0-9]{12}$")),

    /** NEFT, RTGS or IMPS to the lab's bank account, with its UTR; one of digits alone is IMPS's 12, so no card's number fits (ADR-120). */
    BANK_TRANSFER("bank-transfer", Regex("^([0-9]{12}|(?=[0-9]*[A-Z])[A-Z0-9]{12,22})$")),

    /** Part of one of the patient's advances; no money changes hands (ADR-054). */
    ADVANCE("advance"),

    /** A cheque the bank has cleared, from a [PayerReceipt] (ADR-136). */
    CHEQUE("cheque"),

    /** Tax a payer deducted at source and owes the government in the lab's name, from a [PayerReceipt]; no money came (ADR-136). */
    TAX_DEDUCTED("tax-deducted"),

    /** What was paid on a bill cancelled to be billed again, kept as an [Advance] for the new one; no new money came (ADR-139). */
    MOVED("moved"),
    ;

    /** Whether staff can take back a payment made this way: the gateway's own confirmations stand (ADR-139). */
    val isReversible: Boolean get() = this in setOf(CASH, UPI, CARD, BANK_TRANSFER, ADVANCE)

    companion object {
        fun fromCode(code: String): PaymentMethod = entries.first { it.code == code }
    }
}

/** Money taken against a bill; it never changes, but for being marked reversed (ADR-139). */
internal data class Payment(
    val id: PaymentId,
    val billId: BillId,
    val patientId: PatientId,
    val method: PaymentMethod,
    val amount: Paise,
    /** The UPI, card or bank reference, in capitals, as the desk copied it or the gateway confirmed it; null for cash and advances. */
    val reference: String?,
    val receivedAt: Instant,
    val receivedBy: UserId?,
    /** The advance it came from; null unless its method is [PaymentMethod.ADVANCE]. */
    val advanceId: AdvanceId? = null,
    /** The payer's receipt it is part of, which carries its reference; null for one the desk took (ADR-136). */
    val payerReceiptId: UUID? = null,
    /** When it was reversed, since when it pays nothing; null while it stands (ADR-139). */
    val reversedAt: Instant? = null,
)

/** A payment as the desk enters it. */
internal data class PaymentForm(
    val method: PaymentMethod,
    val amount: Paise,
    val reference: String?,
    val advanceId: AdvanceId? = null,
)

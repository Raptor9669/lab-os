package com.labos.billing.internal.domain

import com.labos.billing.BillId
import com.labos.platform.FieldError
import com.labos.platform.Paise
import com.labos.platform.UserId
import com.labos.platform.total
import java.time.Instant
import java.time.LocalDate
import java.util.Locale
import java.util.UUID

internal enum class PayerReceiptStatus(
    val code: String,
) {
    /** A cheque the bank hasn't cleared: its bills are still due, and take nothing else meanwhile. */
    WAITING("waiting"),

    /** The money is in, and its bills have their payments. */
    RECORDED("recorded"),

    /** A cheque the bank returned unpaid; its bills are due as before. */
    RETURNED("returned"),

    /** Money put on the wrong bills, or that the bank took back later; its payments are reversed (ADR-139). */
    REVERSED("reversed"),
    ;

    companion object {
        fun fromCode(code: String): PayerReceiptStatus = entries.first { it.code == code }
    }
}

/** What a payer's money pays of one bill, and the tax the payer deducted from it. */
internal data class PayerReceiptLine(
    val billId: BillId,
    val amount: Paise,
    val tax: Paise,
) {
    /** What it settles of the bill. */
    val settles: Paise get() = amount + tax
}

/** The payer's certificate of the tax it deducted (Form 16A, or what replaces it), as staff recorded it. */
internal data class TaxCertificate(
    val number: String,
    val at: Instant,
    val by: UserId,
)

/**
 * A payer's money for one bill or many, with the tax it deducted (ADR-136): a bank transfer, a cheque, or
 * one UPI or card payment; or the tax alone, learned of after its money (ADR-139).
 */
internal data class PayerReceipt(
    val id: UUID,
    val payerName: String,
    val method: PaymentMethod,
    /** The transfer's, card's or UPI's reference, or the cheque's number; null for tax alone. */
    val reference: String?,
    val bankName: String?,
    val datedOn: LocalDate,
    val lines: List<PayerReceiptLine>,
    val status: PayerReceiptStatus,
    val recordedAt: Instant,
    val recordedBy: UserId,
    val settledAt: Instant? = null,
    val settledBy: UserId? = null,
    val returnReason: String? = null,
    val certificate: TaxCertificate? = null,
    /** When it was reversed, and by whom; null while it stands. */
    val reversedAt: Instant? = null,
    val reversedBy: UserId? = null,
    val version: Int = 1,
) {
    val money: Paise get() = lines.map { it.amount }.total()
    val tax: Paise get() = lines.map { it.tax }.total()

    /** The receipt recorded or returned by [by] at [at], at its next version. */
    fun settled(
        status: PayerReceiptStatus,
        by: UserId,
        at: Instant,
        reason: String? = null,
    ): PayerReceipt = copy(status = status, settledBy = by, settledAt = at, returnReason = reason, version = version + 1)

    /** The receipt reversed by [by] at [at], for [reason], at its next version. */
    fun reversed(
        by: UserId,
        at: Instant,
        reason: String,
    ): PayerReceipt =
        copy(status = PayerReceiptStatus.REVERSED, reversedBy = by, reversedAt = at, returnReason = reason, version = version + 1)

    override fun toString(): String = "PayerReceipt($id, $status)"
}

/** A payer's money as staff enter it. */
internal data class PayerReceiptForm(
    val payerName: String,
    val method: PaymentMethod,
    val reference: String?,
    val bankName: String?,
    val datedOn: LocalDate,
    val lines: List<PayerReceiptLine>,
)

/** How a payer's receipt is written (ADR-136); what its bills can take is checked with them. */
internal object PayerReceiptTerms {
    /** The most bills one receipt covers: a month of a large payer's (ADR-139). */
    const val MAX_LINES = 1_000
    const val MAX_PAYER = 100
    const val MAX_BANK = 60
    const val MAX_CERTIFICATE = 50
    const val MAX_REASON = 200
    private val CHEQUE_NUMBER = Regex("^[0-9]{6}$")
    private val SPACES = Regex("\\s+")

    /** [form] with its text trimmed and its reference in capitals, and every reason it can't be taken as written on [today]. */
    fun checked(
        form: PayerReceiptForm,
        today: LocalDate,
    ): Pair<PayerReceiptForm, List<FieldError>> {
        val tidy =
            form.copy(
                payerName = tidy(form.payerName),
                reference = form.reference?.trim()?.uppercase(Locale.ROOT)?.takeIf { it.isNotEmpty() },
                bankName = form.bankName?.let(::tidy)?.takeIf { it.isNotEmpty() },
            )
        val errors =
            listOfNotNull(
                text("payerName", tidy.payerName, MAX_PAYER),
                referenceError(tidy),
                bankError(tidy),
                if (tidy.datedOn > today) FieldError("datedOn", "Future") else null,
                linesError(tidy),
            )
        return tidy to errors
    }

    private fun referenceError(form: PayerReceiptForm): FieldError? {
        val format = if (form.method == PaymentMethod.CHEQUE) CHEQUE_NUMBER else form.method.deskReference
        return when {
            format == null -> form.reference?.let { FieldError("reference", "NotAllowed") }
            form.reference == null -> FieldError("reference", "Required")
            !format.matches(form.reference) -> FieldError("reference", "Format")
            else -> null
        }
    }

    /** Only a cheque names its bank. */
    private fun bankError(form: PayerReceiptForm): FieldError? =
        if (form.method == PaymentMethod.CHEQUE) {
            text("bankName", form.bankName.orEmpty(), MAX_BANK)
        } else {
            form.bankName?.let { FieldError("bankName", "NotAllowed") }
        }

    private fun linesError(form: PayerReceiptForm): FieldError? {
        val taxOnly = form.method == PaymentMethod.TAX_DEDUCTED
        return when {
            form.lines.isEmpty() -> FieldError("lines", "Required")
            form.lines.size > MAX_LINES -> FieldError("lines", "Size")
            taxOnly && form.lines.any { it.amount != Paise.ZERO } -> FieldError("lines", "TaxOnly")
            !taxOnly && form.lines.all { it.amount <= Paise.ZERO } -> FieldError("lines", "NoMoney")
            else -> null
        }
    }

    /** Why [text], trimmed, can't be kept at [field]: blank, or longer than [max]. */
    fun text(
        field: String,
        text: String,
        max: Int,
    ): FieldError? =
        when {
            text.isEmpty() -> FieldError(field, "Required")
            text.length > max -> FieldError(field, "Size")
            else -> null
        }

    private fun tidy(text: String): String = text.trim().replace(SPACES, " ")
}

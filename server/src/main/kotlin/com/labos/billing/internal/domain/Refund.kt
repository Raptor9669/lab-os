package com.labos.billing.internal.domain

import com.labos.billing.AdvanceId
import com.labos.billing.BillId
import com.labos.billing.PaymentId
import com.labos.billing.RefundId
import com.labos.identity.PatientId
import com.labos.platform.FieldError
import com.labos.platform.Paise
import com.labos.platform.SiteId
import com.labos.platform.UserId
import java.time.Instant

internal enum class RefundStatus(
    val code: String,
) {
    /** Asked for by someone who doesn't approve refunds, waiting for someone who does. */
    PENDING("pending"),

    /** Given back, and its bill cancelled when it asked to. */
    ISSUED("issued"),
    REFUSED("refused"),

    /** Taken back by the requester while it waited. */
    WITHDRAWN("withdrawn"),
    ;

    companion object {
        fun fromCode(code: String): RefundStatus = entries.first { it.code == code }
    }
}

/** What a refund does to its bill or advance (ADR-055, ADR-139). */
internal enum class RefundKind(
    val code: String,
) {
    /** Gives money back; the bill stands as it was issued. */
    REFUND("refund"),

    /** Cancels the bill, gives back what was paid on it, and calls its tests off (ADR-100). */
    CANCELLATION("cancellation"),

    /** Cancels a bill made out wrongly: its tests go on, to be billed again, and its money waits for the new bill as an advance. */
    REBILL("rebill"),

    /** Takes back a payment that never came or was typed wrong, so the bill is due again. */
    REVERSAL("reversal"),

    /** Lowers what is due on the bill, for a test not done or money the lab won't collect; no money moves. */
    CREDIT("credit"),
    ;

    val cancelsBill: Boolean get() = this == CANCELLATION || this == REBILL

    /** Whether the desk hands money back for it, against a numbered receipt. */
    val givesMoney: Boolean get() = this == REFUND || this == CANCELLATION

    companion object {
        fun fromCode(code: String): RefundKind = entries.first { it.code == code }
    }
}

/** Money given back for a bill or an advance, or a bill put right, with a reason (ADR-055, ADR-139). */
internal data class Refund(
    val id: RefundId,
    /** The site of its bill or advance. */
    val siteId: SiteId,
    val patientId: PatientId,
    /** Its bill, or null for an advance. */
    val billId: BillId?,
    /** Its advance, or null for a bill. */
    val advanceId: AdvanceId?,
    val kind: RefundKind,
    /** How the lab pays it back, or how the payment it reverses was recorded; null when no money moves. */
    val method: PaymentMethod?,
    val amount: Paise,
    val reason: String,
    val status: RefundStatus,
    val requestedAt: Instant,
    val requestedBy: UserId,
    /** The payment it reverses; null for every other kind. */
    val paymentId: PaymentId? = null,
    /** Whose day at the desk its money counts in (ADR-056): the requester's, unless the approver hands it back. */
    val countsFor: UserId = requestedBy,
    val decidedAt: Instant? = null,
    val decidedBy: UserId? = null,
    /** Why it was refused. */
    val note: String? = null,
    /** Its receipt, once issued with money in it. */
    val number: String? = null,
    val financialYear: FinancialYear? = null,
    val version: Int = 1,
) {
    init {
        require((billId == null) != (advanceId == null)) { "A refund is for a bill or an advance" }
        require(kind == RefundKind.REFUND || billId != null) { "Only a bill is cancelled, credited or paid" }
        require((kind == RefundKind.REVERSAL) == (paymentId != null)) { "A reversal names its payment" }
        require((method != null) == (amount > Paise.ZERO && kind != RefundKind.CREDIT)) { "Money given back has a method" }
        require(kind == RefundKind.REVERSAL || method != PaymentMethod.ADVANCE) { "A refund is money" }
    }

    /** Whether it is numbered once issued: a receipt for money given back, or a credit note. */
    val isNumbered: Boolean get() = amount > Paise.ZERO && kind != RefundKind.REVERSAL

    /** The refund issued, refused or withdrawn by [by] at [at], at its next version. */
    fun decided(
        status: RefundStatus,
        by: UserId,
        at: Instant,
        note: String? = null,
    ): Refund = copy(status = status, decidedBy = by, decidedAt = at, note = note, version = version + 1)

    override fun toString(): String = "Refund($id, $status)"
}

/** What a biller asks for: money back for a bill or an advance, or a bill put right, and why. */
internal data class RefundForm(
    val billId: BillId?,
    val advanceId: AdvanceId?,
    val kind: RefundKind,
    val amount: Paise?,
    val method: PaymentMethod?,
    val reason: String,
    val paymentId: PaymentId? = null,
)

/** How refunds are checked and numbered (ADR-055). */
internal object RefundTerms {
    const val MAX_TEXT = 200

    /** The most refunds a site issues in a financial year: five digits keep a number within 16 characters. */
    const val MAX_SEQUENCE = 99_999

    private const val DIGITS = 5

    /** The receipt number of a site's [sequence]th refund of [year]: `GGN1/2627/R00042`. */
    fun number(
        prefix: BillPrefix,
        year: FinancialYear,
        sequence: Int,
    ): String {
        require(sequence in 1..MAX_SEQUENCE) { "Refund $sequence of a year is out of range" }
        return "$prefix/${year.code}/R${sequence.toString().padStart(DIGITS, '0')}"
    }

    /** Every reason [form], with its [reason] trimmed, can't be asked for, whatever its bill or advance. */
    fun errors(
        form: RefundForm,
        reason: String,
    ): List<FieldError> =
        listOfNotNull(
            subject(form),
            if (form.kind != RefundKind.REFUND && form.advanceId != null) FieldError("kind", "NotAllowed") else null,
            payment(form),
            amount(form),
            method(form),
            text("reason", reason),
        )

    /** Why [form] doesn't name one bill or advance: neither, or both. */
    private fun subject(form: RefundForm): FieldError? =
        when {
            form.billId == null && form.advanceId == null -> FieldError("billId", "Required")
            form.billId != null && form.advanceId != null -> FieldError("advanceId", "NotAllowed")
            else -> null
        }

    /** Why [form] doesn't name the payment it reverses, or names one for another kind. */
    private fun payment(form: RefundForm): FieldError? =
        when {
            form.kind == RefundKind.REVERSAL -> if (form.paymentId == null) FieldError("paymentId", "Required") else null
            form.paymentId != null -> FieldError("paymentId", "NotAllowed")
            else -> null
        }

    /** Why [form]'s method can't be taken as written; a cancellation's depends on what was paid. */
    private fun method(form: RefundForm): FieldError? =
        when (form.kind) {
            RefundKind.REFUND -> if (form.method == null) FieldError("method", "Required") else null
            RefundKind.CANCELLATION -> null
            else -> form.method?.let { FieldError("method", "NotAllowed") }
        }

    /** Why [form]'s amount can't be taken: given for a kind that settles its own; missing; or nothing. */
    private fun amount(form: RefundForm): FieldError? =
        when {
            form.kind != RefundKind.REFUND && form.kind != RefundKind.CREDIT -> form.amount?.let { FieldError("amountPaise", "NotAllowed") }
            form.amount == null -> FieldError("amountPaise", "Required")
            form.amount <= Paise.ZERO -> FieldError("amountPaise", "Size")
            else -> null
        }

    /** Why [text], trimmed, can't be a reason or note at [field]: blank or too long; null when it can. */
    fun text(
        field: String,
        text: String,
    ): FieldError? =
        when {
            text.isEmpty() -> FieldError(field, "Required")
            text.length > MAX_TEXT -> FieldError(field, "Size")
            else -> null
        }
}

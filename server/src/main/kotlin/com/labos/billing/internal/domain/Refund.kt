package com.labos.billing.internal.domain

import com.labos.billing.AdvanceId
import com.labos.billing.BillId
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

/** Money given back for a bill or an advance, with a reason (ADR-055); one may cancel its bill. */
internal data class Refund(
    val id: RefundId,
    /** The site of its bill or advance. */
    val siteId: SiteId,
    val patientId: PatientId,
    /** Its bill, or null for an advance. */
    val billId: BillId?,
    /** Its advance, or null for a bill. */
    val advanceId: AdvanceId?,
    val cancelsBill: Boolean,
    /** How the lab pays it back; null for a cancellation with nothing to give back. */
    val method: PaymentMethod?,
    val amount: Paise,
    val reason: String,
    val status: RefundStatus,
    val requestedAt: Instant,
    val requestedBy: UserId,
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
        require(!cancelsBill || billId != null) { "Only a bill is cancelled" }
        require((method == null) == (amount == Paise.ZERO)) { "Money given back has a method" }
        require(method != PaymentMethod.ADVANCE) { "A refund is paid back in cash or by UPI" }
    }

    /** The refund issued, refused or withdrawn by [by] at [at], at its next version. */
    fun decided(
        status: RefundStatus,
        by: UserId,
        at: Instant,
        note: String? = null,
    ): Refund = copy(status = status, decidedBy = by, decidedAt = at, note = note, version = version + 1)

    override fun toString(): String = "Refund($id, $status)"
}

/** What a biller asks for: money back for a bill or an advance, or a bill's cancellation, and why. */
internal data class RefundForm(
    val billId: BillId?,
    val advanceId: AdvanceId?,
    val cancelBill: Boolean,
    val amount: Paise?,
    val method: PaymentMethod?,
    val reason: String,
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
            if (form.cancelBill && form.advanceId != null) FieldError("cancelBill", "NotAllowed") else null,
            amount(form),
            if (!form.cancelBill && form.method == null) FieldError("method", "Required") else null,
            text("reason", reason),
        )

    /** Why [form] doesn't name one bill or advance: neither, or both. */
    private fun subject(form: RefundForm): FieldError? =
        when {
            form.billId == null && form.advanceId == null -> FieldError("billId", "Required")
            form.billId != null && form.advanceId != null -> FieldError("advanceId", "NotAllowed")
            else -> null
        }

    /** Why [form]'s amount can't be taken: given to cancel, which gives back what was paid; missing; or nothing. */
    private fun amount(form: RefundForm): FieldError? =
        when {
            form.cancelBill -> form.amount?.let { FieldError("amountPaise", "NotAllowed") }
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

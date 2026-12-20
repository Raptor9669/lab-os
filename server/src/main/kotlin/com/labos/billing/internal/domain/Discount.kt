package com.labos.billing.internal.domain

import com.labos.billing.DiscountId
import com.labos.orders.VisitId
import com.labos.platform.FieldError
import com.labos.platform.Paise
import com.labos.platform.SiteId
import com.labos.platform.UserId
import java.time.Instant

internal enum class DiscountStatus(
    val code: String,
) {
    /** Above the requester's limit, waiting for someone whose limit covers it. */
    PENDING("pending"),

    /** Within the requester's limit, or approved; the visit's bill takes it. */
    APPROVED("approved"),
    REFUSED("refused"),

    /** Taken back by the desk before the visit was billed. */
    WITHDRAWN("withdrawn"),
    ;

    companion object {
        fun fromCode(code: String): DiscountStatus = entries.first { it.code == code }
    }
}

/** A discount on a visit's total, asked for before its bill (ADR-053). */
internal data class Discount(
    val id: DiscountId,
    val visitId: VisitId,
    val visitNumber: String,
    val siteId: SiteId,
    /** The visit's total when the discount was asked for. */
    val subtotal: Paise,
    /** The percent asked for; null when an amount was. */
    val percent: Int?,
    val amount: Paise,
    val reason: String,
    val status: DiscountStatus,
    val requestedAt: Instant,
    val requestedBy: UserId,
    val decidedAt: Instant? = null,
    val decidedBy: UserId? = null,
    /** Why it was refused. */
    val note: String? = null,
    val version: Int = 1,
) {
    /** Waiting or approved: a visit has at most one such. */
    val live: Boolean get() = status == DiscountStatus.PENDING || status == DiscountStatus.APPROVED

    /** Whether a limit of [limitPercent] of the visit's total covers it. */
    fun within(limitPercent: Int): Boolean =
        Math.multiplyExact(amount.value, DiscountTerms.WHOLE) <= Math.multiplyExact(subtotal.value, limitPercent.toLong())

    /** The discount approved, refused or withdrawn by [by] at [at], at its next version. */
    fun decided(
        status: DiscountStatus,
        by: UserId,
        at: Instant,
        note: String? = null,
    ): Discount = copy(status = status, decidedBy = by, decidedAt = at, note = note, version = version + 1)

    override fun toString(): String = "Discount($id, $status)"
}

/** What the desk asks for: a percent or an amount of the visit's total, never both, and why. */
internal data class DiscountForm(
    val percent: Int?,
    val amount: Paise?,
    val reason: String,
)

/** How a discount is worked out and checked (ADR-053). */
internal object DiscountTerms {
    const val MAX_NOTE = 200

    /** A hundred percent. */
    const val WHOLE = 100L

    private const val PAISE_PER_RUPEE = 100L

    /**
     * The amount [form] takes off [subtotal], a percent rounded down so the total left is in whole
     * rupees and the discount never more than asked, with its reason trimmed; or every reason it
     * can't be taken.
     */
    fun checked(
        form: DiscountForm,
        subtotal: Paise,
    ): Pair<Paise, String> {
        val errors = mutableListOf<FieldError>()
        val amount = amountOf(form, subtotal, errors)
        val reason = form.reason.trim()
        note("reason", reason)?.let(errors::add)
        if (errors.isNotEmpty() || amount == null) throw InvalidDiscount(errors)
        return amount to reason
    }

    /** Why [note] can't be kept at [field], or null when it can. */
    fun note(
        field: String,
        note: String,
    ): FieldError? =
        when {
            note.isEmpty() -> FieldError(field, "Required")
            note.length > MAX_NOTE -> FieldError(field, "TooLong")
            else -> null
        }

    /**
     * [percent] of [subtotal], less whatever leaves the total a whole number of rupees: paise
     * can't be paid in cash, and a total with paise would stay due and hold the report (ADR-072).
     * The total is rounded up, so the discount is never more than asked.
     */
    private fun percentOf(
        subtotal: Paise,
        percent: Int,
    ): Paise {
        val asked = Math.multiplyExact(subtotal.value, percent.toLong()) / WHOLE
        val total = Math.ceilDiv(subtotal.value - asked, PAISE_PER_RUPEE) * PAISE_PER_RUPEE
        return Paise((subtotal.value - total).coerceAtLeast(0))
    }

    private fun amountOf(
        form: DiscountForm,
        subtotal: Paise,
        errors: MutableList<FieldError>,
    ): Paise? {
        val amount =
            when {
                form.percent == null && form.amount == null -> {
                    errors += FieldError("percent", "Required")
                    return null
                }

                form.percent != null && form.amount != null -> {
                    errors += FieldError("amountPaise", "NotAllowed")
                    return null
                }

                form.percent != null -> {
                    percentOf(subtotal, form.percent)
                }

                else -> {
                    checkNotNull(form.amount)
                }
            }
        val field = if (form.percent != null) "percent" else "amountPaise"
        return when {
            amount > subtotal -> null.also { errors += FieldError(field, "MoreThanTotal") }
            amount <= Paise.ZERO -> null.also { errors += FieldError(field, "TooSmall") }
            else -> amount
        }
    }
}

package com.labos.billing.internal.domain

import com.labos.billing.DayCloseId
import com.labos.platform.FieldError
import com.labos.platform.Paise
import com.labos.platform.SiteId
import com.labos.platform.UserId
import java.time.Instant
import java.time.LocalDate

/** What the records hold of one person's money at a site in a day (ADR-056). */
internal data class DayTakings(
    val cashIn: Paise,
    val cashOut: Paise,
    val upiIn: Paise,
    val upiOut: Paise,
    val cardIn: Paise,
    val cardOut: Paise,
    /** Bank transfers they recorded, and gave back: the lab checks them against its bank statement, not the close (ADR-120). */
    val bankIn: Paise,
    val bankOut: Paise,
    val billsCount: Int,
    val billed: Paise,
    val discounts: Paise,
    val dues: Paise,
    val fromAdvances: Paise,
    val refundsCount: Int,
) {
    /** Cash in less cash out, in paise; below nothing when more was given back than taken. */
    val expectedCash: Long get() = cashIn.value - cashOut.value

    val expectedUpi: Long get() = upiIn.value - upiOut.value

    val expectedCard: Long get() = cardIn.value - cardOut.value

    /** Whether any money moved, or any bill was issued: a day with nothing to close isn't owed a close. */
    val active: Boolean
        get() =
            listOf(cashIn, cashOut, upiIn, upiOut, cardIn, cardOut, bankIn, bankOut, fromAdvances).any { it > Paise.ZERO } ||
                billsCount > 0 || refundsCount > 0
}

/** The cash of a till besides the day's own (ADR-139): what it started with, and where it went at the close. */
internal data class TillCash(
    val openingFloat: Paise = Paise.ZERO,
    /** Paid into the lab's bank account. */
    val banked: Paise = Paise.ZERO,
    /** Given to a colleague, who counts it from then on. */
    val handedOver: Paise = Paise.ZERO,
    val handedOverTo: UserId? = null,
)

/** One staff member's close of their day at a site, with every figure as it was (ADR-056). */
internal data class DayClose(
    val id: DayCloseId,
    val siteId: SiteId,
    val userId: UserId,
    val date: LocalDate,
    val takings: DayTakings,
    val countedCash: Paise,
    val countedUpi: Paise,
    val countedCard: Paise,
    /** Why the count differs, or why someone else closed the day; null for a day that agrees, closed by who worked it. */
    val reason: String?,
    val closedAt: Instant,
    /** Who closed it: [userId] themselves, or a supervisor for someone who couldn't (ADR-139). */
    val closedBy: UserId = userId,
    val till: TillCash = TillCash(),
) {
    /** Counted less expected cash, in paise; below nothing when short. */
    val cashDifference: Long get() = countedCash.value - expectedCash

    /** What the till should hold: what it started with, and the day's cash. */
    val expectedCash: Long get() = till.openingFloat.value + takings.expectedCash

    /** What stays in the till for the next day. */
    val cashLeft: Paise get() = countedCash - till.banked - till.handedOver

    val upiDifference: Long get() = countedUpi.value - takings.expectedUpi

    val cardDifference: Long get() = countedCard.value - takings.expectedCard

    val differs: Boolean get() = cashDifference != 0L || upiDifference != 0L || cardDifference != 0L

    init {
        require((differs || closedBy != userId) == (reason != null)) {
            "A close gives a reason when its count differs or it isn't one's own"
        }
        require(cashLeft >= Paise.ZERO) { "No more cash leaves a till than was counted" }
    }

    override fun toString(): String = "DayClose($id)"
}

/** What a staff member enters to close their day at a site. */
internal data class DayCloseForm(
    val siteId: SiteId,
    val date: LocalDate,
    val countedCash: Paise,
    val countedUpi: Paise,
    val countedCard: Paise,
    val reason: String?,
    val till: TillCash = TillCash(),
    /** Whose day it is, when a supervisor closes it for them (ADR-139); null for one's own. */
    val forUser: UserId? = null,
)

/** How a close is checked (ADR-056). */
internal object DayCloseTerms {
    const val MAX_REASON = 200

    private const val MAX_CASH = 10_000_000_000L

    /** Why [form]'s float, banked or handed over cash can't be what it says. */
    fun till(form: DayCloseForm): List<FieldError> {
        val till = form.till
        return listOfNotNull(
            if (till.openingFloat.value !in 0..MAX_CASH) FieldError("openingFloatPaise", "Size") else null,
            if (till.banked < Paise.ZERO) FieldError("bankedCashPaise", "Size") else null,
            if (till.handedOver < Paise.ZERO) FieldError("handedOverPaise", "Size") else null,
            if (till.banked + till.handedOver > form.countedCash) FieldError("bankedCashPaise", "MoreThanCounted") else null,
            when {
                till.handedOver > Paise.ZERO && till.handedOverTo == null -> FieldError("handedOverTo", "Required")
                till.handedOver <= Paise.ZERO && till.handedOverTo != null -> FieldError("handedOverTo", "NotAllowed")
                else -> null
            },
        )
    }

    /** Why [reason], trimmed, can't explain a close that [differs]: missing or too long; null when it can. */
    fun reason(
        differs: Boolean,
        reason: String?,
    ): FieldError? =
        when {
            !differs -> null
            reason.isNullOrEmpty() -> FieldError("reason", "Required")
            reason.length > MAX_REASON -> FieldError("reason", "Size")
            else -> null
        }
}

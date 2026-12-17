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

    /** Whether any money moved, or any bill was issued: a day with nothing to close isn't owed a close. */
    val active: Boolean
        get() =
            cashIn > Paise.ZERO || cashOut > Paise.ZERO || upiIn > Paise.ZERO || upiOut > Paise.ZERO ||
                billsCount > 0 || fromAdvances > Paise.ZERO || refundsCount > 0
}

/** One staff member's close of their day at a site, with every figure as it was (ADR-056). */
internal data class DayClose(
    val id: DayCloseId,
    val siteId: SiteId,
    val userId: UserId,
    val date: LocalDate,
    val takings: DayTakings,
    val countedCash: Paise,
    val countedUpi: Paise,
    /** Why the count differs; null when it doesn't. */
    val reason: String?,
    val closedAt: Instant,
) {
    /** Counted less expected cash, in paise; below nothing when short. */
    val cashDifference: Long get() = countedCash.value - takings.expectedCash

    val upiDifference: Long get() = countedUpi.value - takings.expectedUpi

    val differs: Boolean get() = cashDifference != 0L || upiDifference != 0L

    init {
        require(differs == (reason != null)) { "A close gives a reason exactly when its count differs" }
    }

    override fun toString(): String = "DayClose($id)"
}

/** What a staff member enters to close their day at a site. */
internal data class DayCloseForm(
    val siteId: SiteId,
    val date: LocalDate,
    val countedCash: Paise,
    val countedUpi: Paise,
    val reason: String?,
)

/** How a close is checked (ADR-056). */
internal object DayCloseTerms {
    const val MAX_REASON = 200

    /** Why [reason], trimmed, can't explain a count that [differs]: missing or too long; null when it can. */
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

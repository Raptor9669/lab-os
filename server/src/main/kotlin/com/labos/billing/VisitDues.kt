package com.labos.billing

import com.labos.orders.VisitId
import com.labos.platform.Paise

/** How a visit's bill stands, for a module that holds something until the visit is paid for (ADR-072). */
sealed interface BillStanding {
    /** The visit has no bill, so what is due on it isn't known yet. */
    data object NotBilled : BillStanding

    /** The visit's bill was cancelled and its money given back (ADR-055), so the visit isn't paid for. */
    data object Cancelled : BillStanding

    /**
     * The visit is billed on a rate card whose payer settles later, such as a company each month, so
     * nothing waits for its money (ADR-136). One not billed yet is [NotBilled] like any other, or its
     * payer would never be asked for it (ADR-139).
     */
    data object OnCredit : BillStanding

    /** The visit is billed, with [due] still to pay: zero once it is paid. */
    data class Billed(
        val due: Paise,
    ) : BillStanding
}

/**
 * How the current lab's visits stand with billing, for the modules that act on it, such as
 * reporting holding a report for dues (ADR-072). It checks no permission: the use case or listener
 * calling it has checked its own.
 */
interface VisitDues {
    /** How [visit]'s bill stands now. */
    fun standing(visit: VisitId): BillStanding
}

package com.labos.billing

import com.labos.orders.VisitId
import com.labos.platform.Paise

/**
 * What is due on the current lab's visits, for the modules that act on it, such as reporting holding
 * a report for dues (ADR-072). It checks no permission: the use case or listener calling it has
 * checked its own.
 */
interface VisitDues {
    /** What is still due on [visit]'s bill: zero once it is paid, or when the visit has no bill. */
    fun dueOn(visit: VisitId): Paise
}

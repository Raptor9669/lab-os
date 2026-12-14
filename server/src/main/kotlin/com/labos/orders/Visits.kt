package com.labos.orders

import com.labos.identity.PatientId
import com.labos.platform.Paise
import com.labos.platform.SiteId

/** A visit as other modules bill and work on it: where, for whom, and each test at its price. */
data class VisitSummary(
    val id: VisitId,
    val siteId: SiteId,
    val number: String,
    val patientId: PatientId,
    /** The patient's number and name as the visit recorded them. */
    val patientNumber: String,
    val patientName: String,
    val items: List<Item>,
) {
    data class Item(
        val id: OrderItemId,
        val line: Int,
        val testCode: String,
        val testName: String,
        val amount: Paise,
    )

    override fun toString(): String = "VisitSummary($number)"
}

/**
 * The current lab's visits, for the modules that bill and work on them (ADR-040). It checks no
 * permission of its own: the use case calling it has checked its own, including the visit's site.
 */
interface Visits {
    /** [visit], or null when the lab has no such visit. */
    fun find(visit: VisitId): VisitSummary?
}

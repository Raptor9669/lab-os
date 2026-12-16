package com.labos.orders

import com.labos.catalog.TestVersionId
import com.labos.identity.PatientId
import com.labos.identity.Sex
import com.labos.platform.Paise
import com.labos.platform.SiteId
import java.time.LocalDate

/** A visit as other modules bill and work on it: where, for whom, and each test at its version and price. */
data class VisitSummary(
    val id: VisitId,
    val siteId: SiteId,
    val number: String,
    val patientId: PatientId,
    /** Who the patient was, as the visit recorded them. */
    val patientNumber: String,
    val patientName: String,
    val patientSex: Sex,
    val patientBirthDate: LocalDate,
    val patientBirthDateApproximate: Boolean,
    val items: List<Item>,
) {
    data class Item(
        val id: OrderItemId,
        val line: Int,
        val testVersionId: TestVersionId,
        val testCode: String,
        val testName: String,
        val amount: Paise,
    )

    override fun toString(): String = "VisitSummary($number)"
}

/**
 * The current lab's visits, for the modules that bill and work on them (ADR-040, ADR-041). It
 * checks no permission of its own: the use case calling it has checked its own, including the
 * visit's site.
 */
interface Visits {
    /** [visit], or null when the lab has no such visit. */
    fun find(visit: VisitId): VisitSummary?

    /** Of [visits], those the lab has, by ID. */
    fun find(visits: Collection<VisitId>): Map<VisitId, VisitSummary>
}

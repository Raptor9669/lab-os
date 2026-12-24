package com.labos.orders

import com.labos.catalog.PackageId
import com.labos.catalog.TestVersionId
import com.labos.identity.BornBetween
import com.labos.identity.PatientId
import com.labos.identity.ReferringPractitioner
import com.labos.identity.Sex
import com.labos.platform.Paise
import com.labos.platform.SiteId
import com.labos.pricing.RateCardId
import com.labos.pricing.RateCardKind
import java.time.Instant
import java.time.LocalDate

/**
 * The rate card a visit was priced on, as it was when the visit was made, and the reference the
 * card asked for (ADR-051).
 */
data class VisitRateCard(
    val id: RateCardId,
    val kind: RateCardKind,
    val name: String,
    /** What the card asked the desk for, such as "CGHS card number"; null with [reference] when it asked for nothing. */
    val referenceLabel: String?,
    val reference: String?,
) {
    override fun toString(): String = "VisitRateCard($id)"
}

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
    /** The days the patient may have been born on: the birth date alone when they knew it (ADR-128). */
    val patientBorn: BornBetween,
    /** Every test ordered and still to be done, on its own or in a package, by line: a cancelled test isn't among them (ADR-100). */
    val items: List<Item>,
    /** The rate card the visit was priced on; null at the walk-in rate. */
    val rateCard: VisitRateCard? = null,
    /** The packages ordered, by line, each at its price (ADR-052). */
    val packages: List<Package> = emptyList(),
    /** The panels the visit has every test of, by line (ADR-113). */
    val panels: List<Panel> = emptyList(),
    /** Who referred the patient, as the visit recorded them; null when the patient came on their own (ADR-057). */
    val referringDoctor: ReferringPractitioner? = null,
    /** When a visit registered on paper during an outage really happened; null for one registered as it happened (ADR-092). */
    val backEnteredOccurredAt: Instant? = null,
    /** Whether the visit was registered as urgent; its priority never changes. */
    val urgent: Boolean = false,
    /** The tests an amendment took off the visit's signed report, by line, each with why (ADR-141): they aren't among [items]. */
    val withdrawn: List<Withdrawn> = emptyList(),
    /** The patient's pregnancy as the visit records it; null when they aren't pregnant or weren't asked (ADR-110). */
    val pregnancy: Pregnancy? = null,
) {
    /** A pregnancy, [weeks] completed weeks along on the day [asOf]; null weeks when they aren't known. */
    data class Pregnancy(
        val weeks: Int?,
        val asOf: LocalDate,
    )

    /** A test an amendment withdrew from the signed report. */
    data class Withdrawn(
        val testName: String,
        val reason: String,
    ) {
        override fun toString(): String = "Withdrawn"
    }

    data class Item(
        val id: OrderItemId,
        val line: Int,
        val testVersionId: TestVersionId,
        val testCode: String,
        val testName: String,
        /** The test's price; null for a test of a package, which its package's price covers. */
        val amount: Paise?,
        /** The line of the package the test is in; null for a test ordered on its own. */
        val packageLine: Int? = null,
        /** The reference lab that did the test, as our report names it, once sent out (ADR-066). */
        val sentOutTo: String? = null,
        /** The line of the panel the test is in, whose name the report heads it with; null for a test in none (ADR-113). */
        val panelLine: Int? = null,
    )

    /** A package ordered at the visit, as it was then. */
    data class Package(
        val line: Int,
        val id: PackageId,
        val code: String,
        val name: String,
        val amount: Paise,
    )

    /** A panel the visit has, as it was then: the heading its tests are reported under. */
    data class Panel(
        val line: Int,
        val name: String,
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

    /** The visit numbered [number], as its slip prints it, or null when the lab has no such visit. */
    fun findByNumber(number: String): VisitSummary?

    /**
     * The visits made at [site] from [from] until [until] that have a test still to be done or done, each
     * with the lines of its tests not cancelled: what billing checks its bills against (ADR-139).
     */
    fun linesMadeBetween(
        site: SiteId,
        from: Instant,
        until: Instant,
    ): Map<VisitId, Set<Int>>

    /** Every visit made under any of the records [patients], in no particular order. */
    fun idsOf(patients: Collection<PatientId>): List<VisitId>
}

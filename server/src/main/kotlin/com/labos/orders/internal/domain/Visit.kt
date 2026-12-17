package com.labos.orders.internal.domain

import com.labos.catalog.TestId
import com.labos.catalog.TestVersionId
import com.labos.identity.PatientId
import com.labos.identity.Sex
import com.labos.orders.OrderItemId
import com.labos.orders.VisitId
import com.labos.orders.VisitRateCard
import com.labos.platform.Paise
import com.labos.platform.SiteId
import com.labos.platform.UserId
import com.labos.platform.total
import com.labos.pricing.RateCardId
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/** How soon the lab works on a visit's tests: each test has a turnaround for each (ADR-037). */
internal enum class Priority(
    val code: String,
) {
    ROUTINE("routine"),
    URGENT("urgent"),
    ;

    companion object {
        fun fromCode(code: String): Priority = entries.first { it.code == code }
    }
}

/** Where an ordered test stands (plan §3.2). A visit's items start as [ORDERED]; later modules move them on. */
internal enum class OrderItemStatus(
    val code: String,
) {
    ORDERED("ordered"),
    IN_PROCESS("in_process"),
    RESULTED("resulted"),
    TECHNICALLY_VALIDATED("technically_validated"),
    AUTHORISED("authorised"),
    RELEASED("released"),
    DELIVERED("delivered"),
    CANCELLED("cancelled"),
    SENT_OUT("sent_out"),
    RESULT_RECEIVED("result_received"),
    ;

    companion object {
        fun fromCode(code: String): OrderItemStatus = entries.first { it.code == code }
    }
}

/**
 * Who the patient was at the visit (guide §22.11): ranges and the report use this copy, so a later
 * correction to the patient's record doesn't change what a visit showed.
 */
internal data class PatientSnapshot(
    val number: String,
    val fullName: String,
    val sex: Sex,
    val birthDate: LocalDate,
    val birthDateApproximate: Boolean,
    /** As the desk recorded it at the visit; null when it wasn't asked. */
    val pregnant: Boolean?,
) {
    override fun toString(): String = "PatientSnapshot($number)"
}

/** A test ordered at a visit, at the version and price it had then. */
internal data class OrderItem(
    val id: OrderItemId,
    val line: Int,
    val testId: TestId,
    val testVersionId: TestVersionId,
    val testCode: String,
    val testName: String,
    val amount: Paise,
    val status: OrderItemStatus,
)

/** A patient's visit to a site, with the tests ordered at it. */
internal data class Visit(
    val id: VisitId,
    val siteId: SiteId,
    val number: String,
    val patientId: PatientId,
    val priority: Priority,
    val patient: PatientSnapshot,
    val items: List<OrderItem>,
    val createdAt: Instant,
    val createdBy: UserId?,
    /** The rate card the visit was priced on; null at the walk-in rate (ADR-051). */
    val rateCard: VisitRateCard? = null,
) {
    /** What the visit's tests cost, as quoted when they were ordered. */
    val total: Paise get() = items.map { it.amount }.total()
}

/** The visit number the desk calls out (guide §6.4): the site's code, the day in IST and the visit of the day, `GGN1-271015-0042`. */
internal object VisitNumbers {
    private val DAY = DateTimeFormatter.ofPattern("yyMMdd")
    private const val DIGITS = 4

    fun of(
        siteCode: String,
        day: LocalDate,
        sequence: Int,
    ): String {
        require(sequence > 0) { "Visits of a day are numbered from 1" }
        return "$siteCode-${day.format(DAY)}-${sequence.toString().padStart(DIGITS, '0')}"
    }
}

/** A visit as the desk asks for it, before it is checked. */
internal data class VisitForm(
    val siteId: SiteId,
    val patientId: PatientId,
    val priority: Priority,
    val tests: List<TestId>,
    val pregnant: Boolean?,
    /** The rate card to price on; null for the walk-in rate. */
    val rateCard: RateCardId? = null,
    /** What the card asks the desk for, as typed. */
    val reference: String? = null,
)

/** The reference a rate card asks for (REQ-ORDR-004): 1 to 40 letters, digits, spaces, dots, slashes or hyphens. */
internal object RateCardReferences {
    private val FORMAT = Regex("^[A-Za-z0-9][A-Za-z0-9 ./-]{0,39}$")

    /** [typed] with spaces trimmed, if it is a reference; null otherwise. */
    fun parse(typed: String): String? = typed.trim().takeIf { FORMAT.matches(it) }
}

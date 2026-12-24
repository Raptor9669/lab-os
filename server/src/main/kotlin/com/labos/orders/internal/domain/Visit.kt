package com.labos.orders.internal.domain

import com.labos.catalog.PackageId
import com.labos.catalog.TestId
import com.labos.catalog.TestVersionId
import com.labos.identity.BornBetween
import com.labos.identity.PatientId
import com.labos.identity.PractitionerId
import com.labos.identity.ReferringPractitioner
import com.labos.identity.Sex
import com.labos.orders.OrderItemId
import com.labos.orders.VisitId
import com.labos.orders.VisitRateCard
import com.labos.platform.Paise
import com.labos.platform.SiteId
import com.labos.platform.UserId
import com.labos.platform.total
import com.labos.pricing.RateCardId
import java.time.Duration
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

    /**
     * Whether the test is still at the bench, or not started or called off, so the accepted sample
     * carrying it can be rejected (ADR-102): not sent out, validated or on a signed report.
     */
    val atBench: Boolean get() = this == ORDERED || this == IN_PROCESS || this == RESULTED || this == CANCELLED

    /** Whether a signed report in force carries the test. */
    val signed: Boolean get() = this == AUTHORISED || this == RELEASED || this == DELIVERED

    /** Whether the test has all its values, so cancelling it needs approval (ADR-100). */
    val resulted: Boolean get() = this == RESULTED || this == TECHNICALLY_VALIDATED

    companion object {
        fun fromCode(code: String): OrderItemStatus = entries.first { it.code == code }
    }
}

/**
 * The moves an ordered test makes (plan §3.2, ADR-098): the status each leads [to], and the
 * statuses it leads [from]. A move leaves an item in any other status where it is, so a step heard
 * twice, or one that follows a side path, changes nothing it shouldn't.
 */
internal enum class OrderItemMove(
    val to: OrderItemStatus,
    val from: Set<OrderItemStatus>,
) {
    /** The sample carrying the test was accepted (ADR-041). */
    START(OrderItemStatus.IN_PROCESS, setOf(OrderItemStatus.ORDERED)),

    /** The test went to a reference lab (ADR-066). */
    SEND_OUT(OrderItemStatus.SENT_OUT, setOf(OrderItemStatus.IN_PROCESS)),

    /** The reference lab's report came back; its values are then entered as any others. */
    RECEIVE_RESULT(OrderItemStatus.RESULT_RECEIVED, setOf(OrderItemStatus.SENT_OUT)),

    /** The reference lab didn't do the test, or it went to the wrong one: the bench has it again (ADR-143). */
    RECALL(OrderItemStatus.IN_PROCESS, setOf(OrderItemStatus.SENT_OUT, OrderItemStatus.RESULT_RECEIVED)),

    /** The test's values were another sample's, so it waits for its own (ADR-144). */
    UNRESULT(OrderItemStatus.IN_PROCESS, setOf(OrderItemStatus.RESULTED)),

    /**
     * Every parameter of the test has a value. A sent-out test moves too: its values may be typed from
     * the reference lab's report before the report's receipt is recorded, and then it has gone past
     * "result received", which [RECEIVE_RESULT] no longer leads to.
     */
    RESULT(
        OrderItemStatus.RESULTED,
        setOf(OrderItemStatus.IN_PROCESS, OrderItemStatus.SENT_OUT, OrderItemStatus.RESULT_RECEIVED),
    ),

    /** A technologist validated the test. */
    VALIDATE(OrderItemStatus.TECHNICALLY_VALIDATED, RESULT.from + OrderItemStatus.RESULTED),

    /** A signatory signed a report version that carries the test. */
    AUTHORISE(OrderItemStatus.AUTHORISED, VALIDATE.from + OrderItemStatus.TECHNICALLY_VALIDATED),

    /** The signed report went out: a delivery was queued, or it was printed. */
    RELEASE(OrderItemStatus.RELEASED, setOf(OrderItemStatus.AUTHORISED)),

    /** A delivery of the signed report was sent. */
    DELIVER(OrderItemStatus.DELIVERED, RELEASE.from + OrderItemStatus.RELEASED),

    /** The test won't be done (ADR-100): any test no signed report carries. */
    CANCEL(OrderItemStatus.CANCELLED, AUTHORISE.from + OrderItemStatus.ORDERED),

    /** An amendment withdrew the test from the signed report that carried it (ADR-141). */
    WITHDRAW(
        OrderItemStatus.CANCELLED,
        setOf(
            OrderItemStatus.RESULTED,
            OrderItemStatus.TECHNICALLY_VALIDATED,
            OrderItemStatus.AUTHORISED,
            OrderItemStatus.RELEASED,
            OrderItemStatus.DELIVERED,
        ),
    ),

    /** The signed report that carried the test was voided, so nothing signed carries it (ADR-141). */
    UNSIGN(
        OrderItemStatus.TECHNICALLY_VALIDATED,
        setOf(OrderItemStatus.AUTHORISED, OrderItemStatus.RELEASED, OrderItemStatus.DELIVERED),
    ),

    /** The accepted sample carrying the test was rejected, so it waits for the recollected one (ADR-102). */
    RECOLLECT(OrderItemStatus.ORDERED, setOf(OrderItemStatus.IN_PROCESS, OrderItemStatus.RESULTED)),

    /** The test went back to the bench for its report's amendment (ADR-073). */
    REOPEN(
        OrderItemStatus.RESULTED,
        setOf(
            OrderItemStatus.TECHNICALLY_VALIDATED,
            OrderItemStatus.AUTHORISED,
            OrderItemStatus.RELEASED,
            OrderItemStatus.DELIVERED,
        ),
    ),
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
    val born: BornBetween,
    val pregnancy: PregnancyRecord,
) {
    override fun toString(): String = "PatientSnapshot($number)"
}

/** A test ordered at a visit, at the version it had then, and the price it had then or the package it came in. */
internal data class OrderItem(
    val id: OrderItemId,
    val line: Int,
    val testId: TestId,
    val testVersionId: TestVersionId,
    val testCode: String,
    val testName: String,
    /** The test's price; null for a test of a package, which its package's price covers. */
    val amount: Paise?,
    val status: OrderItemStatus,
    /** The line of the visit's package the test is in; null for a test ordered on its own. */
    val packageLine: Int? = null,
    /** The line of the visit's panel the test is in, whose name the report heads it with; null for a test in none (ADR-113). */
    val panelLine: Int? = null,
    /** The reference lab it was sent to, as our report names it, once sent out (ADR-066). */
    val sentOutTo: String? = null,
    /** Why it was cancelled, once it is (ADR-100). */
    val cancelReason: String? = null,
    /** Whether a signed report has carried it, even one being amended now (ADR-100). */
    val reported: Boolean = false,
    /** Whether an amendment took it off the signed report that carried it (ADR-141). */
    val withdrawn: Boolean = false,
) {
    init {
        require((amount == null) == (packageLine != null)) { "A test is priced on its own or by its package" }
    }

    val cancelled: Boolean get() = status == OrderItemStatus.CANCELLED

    /** Whether it can still be cancelled: no signed report has carried it, and it isn't cancelled already (ADR-100). */
    val cancellable: Boolean get() = !reported && status in OrderItemMove.CANCEL.from
}

/** A package ordered at a visit, as it was then, at the price quoted then (ADR-052). */
internal data class VisitPackage(
    val line: Int,
    val packageId: PackageId,
    val code: String,
    val name: String,
    val amount: Paise,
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
    /** The packages ordered, by line (ADR-052). */
    val packages: List<VisitPackage> = emptyList(),
    /** The panels it has every test of, by line (ADR-113). */
    val panels: List<VisitPanel> = emptyList(),
    /** Who referred the patient, as they were when the visit was made; null when the patient came on their own (ADR-057). */
    val referringDoctor: ReferringPractitioner? = null,
    /** How it was registered on paper during an outage, if it was (ADR-092). */
    val backEntry: VisitBackEntry? = null,
    /** When the patient withdrew their consent to testing, while tests of the visit are still unfinished (ADR-133). */
    val testingWithdrawnAt: Instant? = null,
) {
    /** The tests still to be done: every test but the cancelled ones (ADR-100). */
    val liveItems: List<OrderItem> get() = items.filterNot { it.cancelled }

    /**
     * The packages still to be done: one stays, at its whole price, while any of its tests does,
     * because a package's price isn't split among its tests (ADR-052, ADR-100).
     */
    val livePackages: List<VisitPackage>
        get() {
            val lines = liveItems.mapNotNull { it.packageLine }.toSet()
            return packages.filter { it.line in lines }
        }

    /** What the visit's tests and packages still to be done cost, as quoted when they were ordered. */
    val total: Paise get() = (liveItems.mapNotNull { it.amount } + livePackages.map { it.amount }).total()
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
    val pregnancy: PregnancyRecord,
    /** The rate card to price on; null for the walk-in rate. */
    val rateCard: RateCardId? = null,
    /** What the card asks the desk for, as typed. */
    val reference: String? = null,
    /** The packages, in the order the desk added them (ADR-052). */
    val packages: List<PackageId> = emptyList(),
    /** The practitioner who referred the patient; null when the patient came on their own (ADR-057). */
    val referringPractitioner: PractitionerId? = null,
    /** When the visit really happened and the paper form's bill number, for a visit back-entered after an outage (ADR-092). */
    val backEntry: BackEntryForm? = null,
)

/** What the desk gives for a visit registered on paper during an outage (ADR-092), before it is checked. */
internal data class BackEntryForm(
    val occurredAt: Instant,
    val paperReference: String?,
)

/**
 * A visit registered on paper during an outage and entered later (ADR-092): when it really happened,
 * the paper form's bill number, who entered it and when, and the lab admin's review.
 */
internal data class VisitBackEntry(
    val occurredAt: Instant,
    val paperReference: String?,
    val recordedAt: Instant,
    val recordedBy: UserId,
    val reviewedAt: Instant? = null,
    val reviewedBy: UserId? = null,
    val reviewNote: String? = null,
) {
    val reviewed: Boolean get() = reviewedAt != null
}

/** What back-entry accepts (ADR-092). */
internal object BackEntryRules {
    /** How long ago a back-entered visit may have happened. */
    val WINDOW: Duration = Duration.ofDays(7)

    /** The longest review note. */
    const val MAX_NOTE = 500

    private val PAPER_REFERENCE = Regex("^[A-Za-z0-9/-]{1,40}$")

    /** [typed] trimmed, if it is a paper bill number: 1 to 40 letters, digits, slashes or hyphens; null otherwise. */
    fun paperReference(typed: String): String? = typed.trim().takeIf { PAPER_REFERENCE.matches(it) }
}

/** The reference a rate card asks for (REQ-ORDR-004): 1 to 40 letters, digits, spaces, dots, slashes or hyphens. */
internal object RateCardReferences {
    private val FORMAT = Regex("^[A-Za-z0-9][A-Za-z0-9 ./-]{0,39}$")

    /** [typed] with spaces trimmed, if it is a reference; null otherwise. */
    fun parse(typed: String): String? = typed.trim().takeIf { FORMAT.matches(it) }
}

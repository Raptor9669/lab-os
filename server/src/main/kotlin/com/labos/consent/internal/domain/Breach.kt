package com.labos.consent.internal.domain

import com.labos.platform.FieldError
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** A code an assessment names, which each breach notice template gives a text for (ADR-034). */
interface BreachCode {
    val code: String
}

/** What happened. */
enum class BreachKind(
    override val code: String,
) : BreachCode {
    LOST_DEVICE("lost_device"),
    WRONG_RECIPIENT("wrong_recipient"),
    UNAUTHORISED_ACCESS("unauthorised_access"),
    MALWARE("malware"),
    PROCESSOR("processor"),
    PAPER_RECORDS("paper_records"),
    OTHER("other"),
    ;

    companion object {
        fun fromCode(code: String): BreachKind = entries.first { it.code == code }
    }
}

/** The personal data involved. */
enum class BreachData(
    override val code: String,
) : BreachCode {
    IDENTITY("identity"),
    CONTACT("contact"),
    RESULTS("results"),
    REQUISITIONS("requisitions"),
    PAYMENTS("payments"),
    CONSENT("consent"),
    ;

    companion object {
        fun fromCode(code: String): BreachData = entries.first { it.code == code }
    }
}

/** What the breach may mean for a patient. */
enum class BreachConsequence(
    override val code: String,
) : BreachCode {
    UNWANTED_CONTACT("unwanted_contact"),
    FRAUD("fraud"),
    HEALTH_DISCLOSURE("health_disclosure"),
    REPORT_DELAY("report_delay"),
    REPORT_ERROR("report_error"),
    ;

    companion object {
        fun fromCode(code: String): BreachConsequence = entries.first { it.code == code }
    }
}

/** What the lab has done, or is doing, to limit the harm. */
enum class BreachMeasure(
    override val code: String,
) : BreachCode {
    CONTAINED("contained"),
    ACCESS_REVOKED("access_revoked"),
    RECOVERED("recovered"),
    POLICE("police"),
    SAFEGUARDS_REVIEWED("safeguards_reviewed"),
    ;

    companion object {
        fun fromCode(code: String): BreachMeasure = entries.first { it.code == code }
    }
}

/** What a patient can do to protect themselves. */
enum class BreachStep(
    override val code: String,
) : BreachCode {
    BEWARE_CALLS("beware_calls"),
    KEEP_CODES("keep_codes"),
    CHECK_REPORTS("check_reports"),
    TELL_LAB("tell_lab"),
    ;

    companion object {
        fun fromCode(code: String): BreachStep = entries.first { it.code == code }
    }
}

/** What a member of staff reports: what happened, where, when, and when the lab became aware of it. */
data class BreachReported(
    val summary: String,
    val description: String,
    val location: String?,
    val occurredFrom: Instant?,
    val occurredUntil: Instant?,
    val awareAt: Instant,
    val drill: Boolean,
) {
    /** What is wrong with the report at [now]. */
    fun problems(now: Instant): List<FieldError> =
        buildList {
            text("summary", summary, MAX_SUMMARY)?.let(::add)
            text("description", description, MAX_DESCRIPTION)?.let(::add)
            location?.let { text("location", it, MAX_LOCATION) }?.let(::add)
            if (awareAt > now + CLOCK_SKEW) add(FieldError("awareAt", "Future"))
            if (occurredFrom != null && occurredFrom > now + CLOCK_SKEW) add(FieldError("occurredFrom", "Future"))
            if (occurredUntil != null && occurredUntil > now + CLOCK_SKEW) add(FieldError("occurredUntil", "Future"))
            if (occurredFrom != null && occurredUntil != null &&
                occurredUntil < occurredFrom
            ) {
                add(FieldError("occurredUntil", "BeforeStart"))
            }
            if (occurredFrom != null && awareAt < occurredFrom) add(FieldError("awareAt", "BeforeStart"))
        }

    companion object {
        const val MAX_SUMMARY = 200
        const val MAX_DESCRIPTION = 4000
        const val MAX_LOCATION = 500

        /** How far ahead of the server's clock a time may be, for a browser's clock that runs fast. */
        val CLOCK_SKEW: Duration = Duration.ofMinutes(5)
    }
}

/** What the lab admin concludes about an incident, as one version of its assessment. */
data class AssessmentAsked(
    val personalData: Boolean,
    val certIn: Boolean,
    val kind: BreachKind,
    val data: Set<BreachData>,
    val affectedEstimate: Int?,
    val consequences: Set<BreachConsequence>,
    val measures: Set<BreachMeasure>,
    val steps: Set<BreachStep>,
    val impact: String?,
    val mitigation: String?,
    val facts: String?,
    val findings: String?,
    val remedial: String?,
) {
    /** What is wrong with it: a personal data breach names its data, its scale and its likely impact. */
    fun problems(): List<FieldError> =
        buildList {
            if (personalData) {
                if (data.isEmpty()) add(FieldError("data", "Required"))
                if (affectedEstimate == null) add(FieldError("affectedEstimate", "Required"))
                if (impact == null) add(FieldError("impact", "Required"))
            }
            listOf(
                "impact" to impact,
                "mitigation" to mitigation,
                "facts" to facts,
                "findings" to findings,
                "remedial" to remedial,
            ).forEach { (field, value) ->
                value?.let { text(field, it, if (field == "facts") MAX_FACTS else MAX_TEXT) }?.let(::add)
            }
        }

    companion object {
        const val MAX_TEXT = 2000
        const val MAX_FACTS = 4000
    }
}

/** One version of an incident's assessment. */
data class BreachAssessment(
    val version: Int,
    val assessedAt: Instant,
    val assessedBy: UUID,
    val asked: AssessmentAsked,
)

/** A step taken towards CERT-In or the Board: when, and the reference given back. */
data class Notified(
    val at: Instant,
    val reference: String?,
)

/** The later date the Board allowed for its report, and its reference. */
data class BoardExtension(
    val until: Instant,
    val reference: String,
)

/** How an incident closed. */
data class BreachClosure(
    val lessons: String,
    val closedAt: Instant,
    val closedBy: UUID,
)

/** The duties an incident brings, in the order the register shows them. */
enum class Obligation(
    val code: String,
) {
    CERT_IN("cert_in"),
    BOARD_INTIMATION("board_intimation"),
    PATIENTS("patients"),
    BOARD_REPORT("board_report"),
    ;

    companion object {
        fun fromCode(code: String): Obligation = entries.first { it.code == code }
    }
}

enum class ObligationStatus(
    val code: String,
) {
    DUE("due"),
    OVERDUE("overdue"),
    DONE("done"),
    NOT_REQUIRED("not_required"),
}

/** Where one duty stands: its deadline, absent for one due without delay, and when it was done. */
data class ObligationStanding(
    val obligation: Obligation,
    val status: ObligationStatus,
    val dueAt: Instant?,
    val doneAt: Instant?,
    val reference: String?,
)

/** The time limits that run from when the lab became aware of an incident (ADR-034). */
data class BreachDeadlines(
    /** CERT-In's Directions of April 2022, direction (ii). */
    val certIn: Duration,
    /** DPDP Rules 7(2)(b). */
    val boardReport: Duration,
)

/**
 * An incident in the breach register (REQ-CONS-008). It names no patient: [patientNoticeFixed]
 * says when the patients' notice was fixed, as the first affected patients were added, which is
 * not yet when they were told.
 */
data class BreachIncident(
    val id: UUID,
    val drill: Boolean,
    val summary: String,
    val description: String,
    val location: String?,
    val occurredFrom: Instant?,
    val occurredUntil: Instant?,
    val awareAt: Instant,
    val reportedAt: Instant,
    val reportedBy: UUID,
    val assessment: BreachAssessment?,
    val certIn: Notified?,
    val boardIntimation: Notified?,
    val boardExtension: BoardExtension?,
    val boardReport: Notified?,
    val patientNoticeFixed: Instant?,
    val closure: BreachClosure?,
) {
    val assessmentVersion: Int get() = assessment?.version ?: 0

    /** Whether the latest assessment says it isn't a personal data breach. */
    private val notPersonal: Boolean get() = assessment?.asked?.personalData == false

    /**
     * Where each duty stands at [now], CERT-In's first and the Board's report last. Telling the
     * patients is done at [patientsTold], when the last on the list was told; it is due while that
     * is null: nobody is listed yet, or someone still waits for their message or can't be reached.
     */
    fun obligations(
        now: Instant,
        deadlines: BreachDeadlines,
        patientsTold: Instant?,
    ): List<ObligationStanding> {
        val boardReportDue = boardExtension?.until ?: (awareAt + deadlines.boardReport)
        return listOf(
            standing(Obligation.CERT_IN, certIn, assessment?.asked?.certIn == false, awareAt + deadlines.certIn, now),
            standing(Obligation.BOARD_INTIMATION, boardIntimation, notPersonal, null, now),
            standing(Obligation.PATIENTS, patientsTold?.let { Notified(it, null) }, notPersonal, null, now),
            standing(Obligation.BOARD_REPORT, boardReport, notPersonal, boardReportDue, now),
        )
    }

    private fun standing(
        obligation: Obligation,
        done: Notified?,
        notRequired: Boolean,
        dueAt: Instant?,
        now: Instant,
    ): ObligationStanding {
        val status =
            when {
                done != null -> ObligationStatus.DONE
                notRequired -> ObligationStatus.NOT_REQUIRED
                dueAt != null && now > dueAt -> ObligationStatus.OVERDUE
                else -> ObligationStatus.DUE
            }
        return ObligationStanding(obligation, status, dueAt, done?.at, done?.reference)
    }
}

/** One entry in an incident's timeline. */
enum class BreachEventKind(
    val code: String,
) {
    REPORTED("reported"),
    ASSESSED("assessed"),
    NOTE("note"),
    CERT_IN_REPORTED("cert_in_reported"),
    BOARD_INTIMATED("board_intimated"),
    BOARD_EXTENDED("board_extended"),
    BOARD_REPORTED("board_reported"),
    PATIENTS_ADDED("patients_added"),
    PATIENTS_TOLD_OTHERWISE("patients_told_otherwise"),
    CLOSED("closed"),
    ;

    companion object {
        fun fromCode(code: String): BreachEventKind = entries.first { it.code == code }
    }
}

/** A step or note in an incident's timeline, with what it needs of [note], [version], [reference], [count] and [until]. */
data class BreachEvent(
    val id: UUID,
    val at: Instant,
    val actor: UUID?,
    val kind: BreachEventKind,
    val note: String? = null,
    val version: Int? = null,
    val reference: String? = null,
    val count: Int? = null,
    val until: Instant? = null,
)

/**
 * How an incident's patients stand: told, by message or another way; waiting for their message to
 * go; unreachable, so the lab tells them another way; or held by a drill.
 */
data class RecipientCounts(
    /** Everyone told: by a message the provider took, or another way. */
    val told: Int,
    /** Of [told], those the lab told another way. */
    val toldOtherwise: Int,
    val waiting: Int,
    val unreachable: Int,
    val held: Int,
) {
    val total: Int get() = told + waiting + unreachable + held

    /** Whether someone is listed and nobody is left to tell; a drill's patients are held, and never told. */
    val everyoneTold: Boolean get() = total > 0 && waiting == 0 && unreachable == 0
}

/** How a patient on an incident's list stands. */
enum class RecipientStatus(
    val code: String,
) {
    /** Listed; no message written yet. */
    WAITING("waiting"),

    /** Their message is queued with the provider, and not yet taken. */
    QUEUED("queued"),

    /** The provider took their message. */
    TOLD("told"),

    /** No mobile number on their record, or their message failed for good. */
    UNREACHABLE("unreachable"),

    /** Unreachable by message, and told another way by the lab. */
    TOLD_OTHERWISE("told_otherwise"),

    /** Counted by a drill, which tells nobody. */
    HELD("held"),
}

/** The admin's choice of affected patients: those registered in a period, or by their patient numbers. */
sealed interface PatientSelection {
    /** Registered on [from] to [until], IST days, either end open. */
    data class Registered(
        val from: LocalDate?,
        val until: LocalDate?,
    ) : PatientSelection

    data class Numbers(
        val numbers: List<String>,
    ) : PatientSelection
}

private fun text(
    field: String,
    value: String,
    max: Int,
): FieldError? =
    when {
        value.isBlank() -> FieldError(field, "Required")
        value.trim().length > max -> FieldError(field, "Size")
        else -> null
    }

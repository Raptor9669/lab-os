package com.labos.consent.internal.domain

import com.labos.identity.PatientId
import com.labos.platform.FieldError
import java.time.Duration
import java.time.Instant
import java.util.UUID

/** The rights a patient can ask the lab to act on (DPDP Act §11 to §14, ADR-033). */
internal enum class RightsRequestType(
    val code: String,
) {
    /** A summary of the personal data the lab holds and what it does with it (§11). */
    ACCESS("access"),

    /** Correcting, completing or updating it (§12). */
    CORRECTION("correction"),

    /** Erasing it, except what another law requires the lab to keep (§12, plan §4.7). */
    ERASURE("erasure"),

    /** Naming someone to act for the patient on their death or incapacity (§14). */
    NOMINATION("nomination"),

    /** A complaint about how the lab treats their data (§13). */
    GRIEVANCE("grievance"),
    ;

    companion object {
        fun fromCode(code: String): RightsRequestType? = entries.firstOrNull { it.code == code }
    }
}

/** How a request reached the lab. */
internal enum class RequestChannel(
    val code: String,
) {
    DESK("desk"),
    PHONE("phone"),
    EMAIL("email"),
    LETTER("letter"),

    /** On the patient's privacy page. */
    WEB("web"),
    ;

    companion object {
        /** The ways staff record a request; the privacy page is the patient's own. */
        val STAFF: List<RequestChannel> = listOf(DESK, PHONE, EMAIL, LETTER)

        fun fromCode(code: String): RequestChannel = entries.first { it.code == code }
    }
}

/** The kinds of identity document staff may see at the desk. Only the kind is kept, never the number. */
internal enum class IdentityDocument(
    val code: String,
) {
    AADHAAR("aadhaar"),
    PAN("pan"),
    VOTER_ID("voter_id"),
    DRIVING_LICENCE("driving_licence"),
    PASSPORT("passport"),
    OTHER("other"),
    ;

    companion object {
        fun fromCode(code: String): IdentityDocument = entries.first { it.code == code }
    }
}

/** How the patient's identity was checked: a code sent to a number on their record, or a document seen. */
internal sealed interface IdentityCheck {
    val checkedAt: Instant

    /** The member of staff who checked; null when the patient entered a code on their privacy page. */
    val checkedBy: UUID?

    data class Code(
        val mobileCheckId: UUID,
        override val checkedAt: Instant,
        override val checkedBy: UUID?,
    ) : IdentityCheck

    data class Document(
        val kind: IdentityDocument,
        override val checkedAt: Instant,
        override val checkedBy: UUID,
    ) : IdentityCheck
}

/** Whom a patient names to act for them. */
internal data class Nominee(
    val name: String,
    /** Their relationship to the patient, as identity's contacts name it, such as `spouse`. */
    val relationship: String,
    val mobile: String,
) {
    override fun toString(): String = "Nominee(relationship=$relationship)"

    companion object {
        val RELATIONSHIPS = listOf("parent", "spouse", "child", "sibling", "guardian", "relative", "other")
        const val MAX_NAME = 100
        val MOBILE_FORMAT = Regex("^[6-9][0-9]{9}$")
    }
}

internal enum class RequestOutcome(
    val code: String,
) {
    COMPLETED("completed"),

    /** Done in part: for an erasure, records another law requires were kept. */
    PARTLY_COMPLETED("partly_completed"),
    REFUSED("refused"),
    ;

    companion object {
        fun fromCode(code: String): RequestOutcome = entries.first { it.code == code }
    }
}

/** How a request ended: what the lab told the patient, and, for an erasure, which records it kept. */
internal data class RequestClosure(
    val outcome: RequestOutcome,
    val response: String,
    /** The retention schedule's entries for the records kept. */
    val kept: List<String>,
    val closedAt: Instant,
    val closedBy: UUID,
)

internal enum class RequestStatus(
    val code: String,
) {
    /** Waiting for the patient's identity to be checked. */
    RECEIVED("received"),
    IN_PROGRESS("in_progress"),
    CLOSED("closed"),
}

/** Where an open request stands against its deadline. */
internal enum class RequestTimer(
    val code: String,
) {
    ON_TIME("on_time"),
    DUE_SOON("due_soon"),
    OVERDUE("overdue"),
}

/** A patient's request to act on one of their rights (REQ-CONS-006). */
internal data class RightsRequest(
    val id: UUID,
    val patientId: PatientId,
    val type: RightsRequestType,
    val channel: RequestChannel,
    val receivedAt: Instant,
    /** The member of staff who recorded it; null on the privacy page. */
    val receivedBy: UUID?,
    /** The privacy link the patient used; null when staff recorded it. */
    val privacyLinkId: UUID?,
    /** The language the patient is written to in. */
    val language: String,
    val details: String,
    val nominee: Nominee?,
    val dueAt: Instant,
    val identity: IdentityCheck?,
    val closure: RequestClosure?,
) {
    init {
        require((type == RightsRequestType.NOMINATION) == (nominee != null)) { "A nomination, and only one, names a nominee" }
        require((channel == RequestChannel.WEB) == (privacyLinkId != null)) { "A request on the web is made through a link" }
        require((channel == RequestChannel.WEB) == (receivedBy == null)) { "Staff record every request but the privacy page's" }
    }

    val status: RequestStatus
        get() =
            when {
                closure != null -> RequestStatus.CLOSED
                identity != null -> RequestStatus.IN_PROGRESS
                else -> RequestStatus.RECEIVED
            }

    /** Where the request stands at [now] against its deadline, escalated [lead] before it; null once closed. */
    fun timerAt(
        now: Instant,
        lead: Duration,
    ): RequestTimer? =
        when {
            closure != null -> null
            !now.isBefore(dueAt) -> RequestTimer.OVERDUE
            !now.isBefore(dueAt - lead) -> RequestTimer.DUE_SOON
            else -> RequestTimer.ON_TIME
        }

    override fun toString(): String = "RightsRequest(id=$id, type=$type, channel=$channel, status=$status)"

    companion object {
        const val MAX_TEXT = 2000
    }
}

/** What a patient asks, as it arrived, before it is checked: on the privacy page or from the desk. */
internal data class RequestAsked(
    val type: RightsRequestType,
    val details: String,
    val nominee: Nominee?,
    val language: String,
) {
    override fun toString(): String = "RequestAsked(type=$type, language=$language)"

    /** What is wrong with it, against the [languages] the lab writes to patients in, each as a field error. */
    fun problems(languages: List<String>): List<FieldError> =
        buildList {
            if (details.isBlank()) add(FieldError("details", "Required"))
            if (details.length > RightsRequest.MAX_TEXT) add(FieldError("details", "Size"))
            if (language !in languages) add(FieldError("language", "Unknown"))
            when {
                type != RightsRequestType.NOMINATION && nominee != null -> add(FieldError("nominee", "NotAllowed"))
                type == RightsRequestType.NOMINATION && nominee == null -> add(FieldError("nominee", "Required"))
                nominee != null -> addAll(nomineeProblems(nominee))
            }
        }

    private fun nomineeProblems(nominee: Nominee): List<FieldError> =
        buildList {
            if (nominee.name.isBlank()) add(FieldError("nominee.name", "Required"))
            if (nominee.name.length > Nominee.MAX_NAME) add(FieldError("nominee.name", "Size"))
            if (nominee.relationship !in Nominee.RELATIONSHIPS) add(FieldError("nominee.relationship", "Unknown"))
            if (!Nominee.MOBILE_FORMAT.matches(nominee.mobile)) add(FieldError("nominee.mobile", "Pattern"))
        }
}

/** How the admin closes a request, before it is checked against the request. */
internal data class ClosureAsked(
    val outcome: RequestOutcome,
    val response: String,
    val kept: List<String>,
) {
    override fun toString(): String = "ClosureAsked(outcome=$outcome, kept=$kept)"

    /**
     * What is wrong with closing [request] so, as field errors. Work needs the patient's identity
     * checked, so a request without a check can only be refused. Only an erasure keeps records,
     * each named by an entry of the retention schedule about patients, [entries], and only when it
     * wasn't completed.
     */
    fun problems(
        request: RightsRequest,
        entries: Set<String>,
    ): List<FieldError> =
        buildList {
            if (response.isBlank()) add(FieldError("response", "Required"))
            if (response.length > RightsRequest.MAX_TEXT) add(FieldError("response", "Size"))
            if (request.identity == null && outcome != RequestOutcome.REFUSED) add(FieldError("outcome", "IdentityNotChecked"))
            val keeps = request.type == RightsRequestType.ERASURE && outcome != RequestOutcome.COMPLETED
            if (!keeps && kept.isNotEmpty()) add(FieldError("kept", "NotAllowed"))
            if (keeps && outcome == RequestOutcome.PARTLY_COMPLETED && kept.isEmpty()) add(FieldError("kept", "Required"))
            kept.forEachIndexed { index, key ->
                when {
                    key !in entries -> add(FieldError("kept[$index]", "Unknown"))
                    kept.indexOf(key) < index -> add(FieldError("kept[$index]", "Duplicate"))
                }
            }
        }
}

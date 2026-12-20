package com.labos.results.internal.domain

import com.labos.platform.FieldError
import com.labos.platform.UserId
import com.labos.results.TestResultId
import java.time.Duration
import java.time.Instant
import java.util.UUID

@JvmInline
value class CriticalAlertId(
    val value: UUID,
)

/** How an alert closed: someone was told, or its critical value was replaced by one that isn't (ADR-068). */
enum class AlertClosure(
    val code: String,
) {
    CALLED("called"),
    REPLACED("replaced"),
    ;

    companion object {
        fun fromCode(code: String): AlertClosure = entries.first { it.code == code }
    }
}

/** Where an alert stands now: open, open past its time, or closed as [AlertClosure] says. */
enum class AlertStatus {
    OPEN,
    OVERDUE,
    CALLED,
    REPLACED,
}

/** Whom a call reached or tried to reach. */
enum class CallRelation(
    val code: String,
) {
    DOCTOR("doctor"),
    PATIENT("patient"),
    RELATIVE("relative"),
    OTHER("other"),
    ;

    companion object {
        fun fromCode(code: String): CallRelation? = entries.firstOrNull { it.code == code }
    }
}

/** One call about an alert (REQ-RSLT-010). Never changed. */
data class CriticalCall(
    val id: UUID,
    val calledAt: Instant,
    val calledBy: UserId,
    val person: String,
    val relation: CallRelation,
    val phone: String,
    val reached: Boolean,
    /** The listener's read-back, in their words; present exactly when the call reached them. */
    val readBack: String?,
    val note: String?,
)

/**
 * An alert a test result's critical value opened (REQ-RSLT-009): due within the lab's call time,
 * and closed by a call that reaches someone, or when the critical value is replaced.
 */
data class CriticalAlert(
    val id: CriticalAlertId,
    val testResultId: TestResultId,
    /** The result and revision whose critical value opened it. */
    val resultId: UUID,
    val revision: Int,
    val openedAt: Instant,
    val dueAt: Instant,
    val closedAt: Instant?,
    val closedAs: AlertClosure?,
    val calls: List<CriticalCall>,
    /** When the escalation contact was sent the alert, still open at its due time (ADR-088). */
    val escalatedAt: Instant? = null,
    /**
     * The alert whose call this one corrects (ADR-105): someone was told of a critical value since
     * replaced by one that isn't, and is owed a call back. Null for an alert a critical value opened.
     */
    val corrects: CriticalAlertId? = null,
) {
    val open: Boolean get() = closedAt == null

    /** Whether a correction after this alert owes a call back: someone was reached about it, and it is no call back itself. */
    val owesCallBack: Boolean get() = closedAs == AlertClosure.CALLED && corrects == null

    fun status(now: Instant): AlertStatus =
        when (closedAs) {
            AlertClosure.CALLED -> AlertStatus.CALLED
            AlertClosure.REPLACED -> AlertStatus.REPLACED
            null -> if (now.isAfter(dueAt)) AlertStatus.OVERDUE else AlertStatus.OPEN
        }
}

/** Whom an overdue alert is sent to (ADR-088): one of the lab's staff, such as the pathologist on call. */
data class EscalationContact(
    val name: String,
    /** An Indian mobile number: ten digits, starting 6 to 9. */
    val mobile: String,
) {
    override fun toString(): String = "EscalationContact(******${mobile.takeLast(LAST_DIGITS)})"

    private companion object {
        const val LAST_DIGITS = 4
    }
}

/**
 * The lab's call time (ADR-068): how long staff have to tell someone of a critical value; and the
 * contact an alert still open at its time is sent to, if the lab names one (ADR-088).
 */
data class CriticalPolicy(
    val callWithinMinutes: Int,
    val escalation: EscalationContact? = null,
) {
    fun dueFrom(openedAt: Instant): Instant = openedAt.plus(Duration.ofMinutes(callWithinMinutes.toLong()))

    companion object {
        const val DEFAULT_MINUTES = 30
        const val MIN_MINUTES = 5
        const val MAX_MINUTES = 240
        const val MAX_NAME_LENGTH = 100
        val DEFAULT = CriticalPolicy(DEFAULT_MINUTES)
        private val MOBILE = Regex("^[6-9][0-9]{9}$")

        /** [minutes] and the escalation contact's [name] and [mobile], both or neither, as a policy, if the lab may set it. */
        fun of(
            minutes: Int,
            name: String? = null,
            mobile: String? = null,
        ): CriticalPolicy {
            val contactName = name?.trim()?.takeIf { it.isNotEmpty() }
            val contactMobile = mobile?.trim()?.takeIf { it.isNotEmpty() }
            val errors =
                listOfNotNull(
                    FieldError("callWithinMinutes", "Range").takeIf { minutes !in MIN_MINUTES..MAX_MINUTES },
                    FieldError("escalation.name", "Required").takeIf { contactName == null && contactMobile != null },
                    FieldError("escalation.name", "Size").takeIf { contactName != null && contactName.length > MAX_NAME_LENGTH },
                    FieldError("escalation.mobile", "Required").takeIf { contactMobile == null && contactName != null },
                    FieldError("escalation.mobile", "Pattern").takeIf { contactMobile != null && !MOBILE.matches(contactMobile) },
                )
            if (errors.isNotEmpty()) throw InvalidCriticalPolicy(errors)
            val contact = if (contactName != null && contactMobile != null) EscalationContact(contactName, contactMobile) else null
            return CriticalPolicy(minutes, contact)
        }
    }
}

/** A call as staff describe it, before it is checked. */
data class CallForm(
    val person: String,
    val relation: String,
    val phone: String,
    val reached: Boolean,
    val readBack: String?,
    val note: String?,
)

/** A call's details, checked: whom, the number, and the read-back when they were reached. */
data class CallDetails(
    val person: String,
    val relation: CallRelation,
    val phone: String,
    val reached: Boolean,
    val readBack: String?,
    val note: String?,
) {
    companion object {
        const val MAX_PERSON = 100
        const val MAX_TEXT = 500
        private val PHONE = Regex("""^\+?[0-9][0-9 -]{2,19}$""")
        private val CONTROL = Regex("""\p{Cntrl}""")

        fun of(form: CallForm): CallDetails {
            val errors = mutableListOf<FieldError>()
            val person = text(form.person, "person", MAX_PERSON, errors)
            val relation = CallRelation.fromCode(form.relation) ?: null.also { errors += FieldError("relation", "Unknown") }
            val phone = form.phone.trim()
            if (!PHONE.matches(phone)) errors += FieldError("phone", "Format")
            val readBack = form.readBack?.takeIf { form.reached }?.let { text(it, "readBack", MAX_TEXT, errors) }
            if (form.reached && form.readBack.isNullOrBlank()) errors += FieldError("readBack", "Required")
            val note = form.note?.takeIf { it.isNotBlank() }?.let { text(it, "note", MAX_TEXT, errors) }
            if (errors.isNotEmpty()) throw InvalidCriticalCall(errors)
            return CallDetails(checkNotNull(person), checkNotNull(relation), phone, form.reached, readBack, note)
        }

        private fun text(
            value: String,
            field: String,
            max: Int,
            errors: MutableList<FieldError>,
        ): String? {
            val trimmed = value.trim()
            return when {
                trimmed.isEmpty() -> null.also { errors += FieldError(field, "Required") }
                trimmed.length > max || CONTROL.containsMatchIn(trimmed) -> null.also { errors += FieldError(field, "Format") }
                else -> trimmed
            }
        }
    }
}

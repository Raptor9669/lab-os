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
    /** The messages that sent the alert, still open at its due time, to the lab's contacts, in order (ADR-088, ADR-146). */
    val escalations: List<Escalation> = emptyList(),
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

/** Which of the lab's escalation contacts a message went to: the second only once the first's failed (ADR-146). */
enum class EscalationStep(
    val code: String,
) {
    FIRST("first"),
    SECOND("second"),
}

/** One message that sent an overdue alert to a contact: when it was queued, and when it failed for good, if it did. */
data class Escalation(
    val contact: EscalationStep,
    val sentAt: Instant,
    val failedAt: Instant? = null,
)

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

/** An escalation contact as the lab admin gives it, before it is checked. */
data class ContactForm(
    val name: String?,
    val mobile: String?,
)

/**
 * The lab's call time (ADR-068): how long staff have to tell someone of a critical value; the
 * contact an alert still open at its time is sent to, if the lab names one (ADR-088); and the second,
 * tried when the first one's message fails for good (ADR-146).
 */
data class CriticalPolicy(
    val callWithinMinutes: Int,
    val escalation: EscalationContact? = null,
    val secondEscalation: EscalationContact? = null,
) {
    fun contact(step: EscalationStep): EscalationContact? =
        when (step) {
            EscalationStep.FIRST -> escalation
            EscalationStep.SECOND -> secondEscalation
        }

    fun dueFrom(openedAt: Instant): Instant = openedAt.plus(Duration.ofMinutes(callWithinMinutes.toLong()))

    companion object {
        const val DEFAULT_MINUTES = 30
        const val MIN_MINUTES = 5
        const val MAX_MINUTES = 240
        const val MAX_NAME_LENGTH = 100
        val DEFAULT = CriticalPolicy(DEFAULT_MINUTES)
        private val MOBILE = Regex("^[6-9][0-9]{9}$")

        /**
         * [minutes], the escalation contact and the second one as a policy, if the lab may set it: each
         * contact with both its name and its mobile number, or neither, and a second only after a first.
         */
        fun of(
            minutes: Int,
            escalation: ContactForm? = null,
            secondEscalation: ContactForm? = null,
        ): CriticalPolicy {
            val errors = mutableListOf<FieldError>()
            if (minutes !in MIN_MINUTES..MAX_MINUTES) errors += FieldError("callWithinMinutes", "Range")
            val first = contact(escalation, "escalation", errors)
            val second = contact(secondEscalation, "secondEscalation", errors)
            if (errors.isEmpty() && second != null) {
                if (first == null) errors += FieldError("escalation.name", "Required")
                if (first?.mobile == second.mobile) errors += FieldError("secondEscalation.mobile", "Duplicate")
            }
            if (errors.isNotEmpty()) throw InvalidCriticalPolicy(errors)
            return CriticalPolicy(minutes, first, second)
        }

        /** [form]'s contact, or null when it names none; what is wrong with it is added to [errors], under [field]. */
        private fun contact(
            form: ContactForm?,
            field: String,
            errors: MutableList<FieldError>,
        ): EscalationContact? {
            val name = form?.name?.trim().orEmpty()
            val mobile = form?.mobile?.trim().orEmpty()
            if (name.isEmpty() && mobile.isEmpty()) return null
            when {
                name.isEmpty() -> errors += FieldError("$field.name", "Required")
                name.length > MAX_NAME_LENGTH -> errors += FieldError("$field.name", "Size")
            }
            when {
                mobile.isEmpty() -> errors += FieldError("$field.mobile", "Required")
                !MOBILE.matches(mobile) -> errors += FieldError("$field.mobile", "Pattern")
            }
            return EscalationContact(name, mobile)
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

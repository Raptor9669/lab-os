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
) {
    val open: Boolean get() = closedAt == null

    fun status(now: Instant): AlertStatus =
        when (closedAs) {
            AlertClosure.CALLED -> AlertStatus.CALLED
            AlertClosure.REPLACED -> AlertStatus.REPLACED
            null -> if (now.isAfter(dueAt)) AlertStatus.OVERDUE else AlertStatus.OPEN
        }
}

/** The lab's call time (ADR-068): how long staff have to tell someone of a critical value. */
data class CriticalPolicy(
    val callWithinMinutes: Int,
) {
    fun dueFrom(openedAt: Instant): Instant = openedAt.plus(Duration.ofMinutes(callWithinMinutes.toLong()))

    companion object {
        const val DEFAULT_MINUTES = 30
        const val MIN_MINUTES = 5
        const val MAX_MINUTES = 240
        val DEFAULT = CriticalPolicy(DEFAULT_MINUTES)

        /** [minutes] as a policy, if the lab may set it. */
        fun of(minutes: Int): CriticalPolicy {
            if (minutes !in MIN_MINUTES..MAX_MINUTES) {
                throw InvalidCriticalPolicy(listOf(FieldError("callWithinMinutes", "Range")))
            }
            return CriticalPolicy(minutes)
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

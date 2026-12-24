package com.labos.consent.internal.domain

import com.labos.identity.BornBetween
import com.labos.platform.FieldError
import java.time.LocalDate

/** The parent or lawful guardian who chose for a patient, and whose number the code went to (ADR-132). */
internal data class Guardian(
    val name: String,
    val relationship: String,
) {
    override fun toString(): String = "Guardian(relationship=$relationship)"

    companion object {
        const val MAX_NAME = 100
        const val NAME_FIELD = "guardianName"
        private const val PARENT = "parent"
        private const val GUARDIAN = "guardian"

        /** A child is anyone who hasn't completed this many years (DPDP Act 2023, section 2(f)). */
        private const val ADULT_AT_YEARS = 18L

        /** Whether someone [born] then may still be a child on [day]: the latest day they may have been born on decides. */
        fun neededFor(
            born: BornBetween,
            day: LocalDate,
        ): Boolean = born.until.plusYears(ADULT_AT_YEARS).isAfter(day)

        /** Whether a number the record has as [relationship]'s can confirm a child's choices. */
        fun holds(relationship: String): Boolean = relationship == PARENT || relationship == GUARDIAN

        /**
         * Who chose for a patient, given the [name] entered and whose number the code went to: a
         * parent or guardian for a [child], and for an adult nobody but their guardian.
         */
        fun choosing(
            child: Boolean,
            name: String?,
            relationship: String,
        ): Guardian? {
            val given = name?.trim()?.ifEmpty { null }
            if (child && !holds(relationship)) throw GuardianNumberNeeded()
            val problem =
                when {
                    child && given == null -> "Required"
                    given == null -> return null
                    given.length > MAX_NAME -> "Size"
                    !child && relationship != GUARDIAN -> "NotAllowed"
                    else -> null
                }
            if (problem != null) throw InvalidCapture(listOf(FieldError(NAME_FIELD, problem)))
            return given?.let { Guardian(it, relationship) }
        }
    }
}

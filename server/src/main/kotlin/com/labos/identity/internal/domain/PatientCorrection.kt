package com.labos.identity.internal.domain

import com.labos.identity.PatientId
import com.labos.identity.Sex
import com.labos.platform.FieldError
import com.labos.platform.InvalidInput
import com.labos.platform.UserId
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/**
 * The corrected name, sex and birth date as the desk gave them, and why, before they are checked
 * (ADR-103). Without a [birth], the birth date stays: one worked out from an age can't be given again.
 */
data class CorrectionForm(
    val fullName: String,
    val sex: Sex,
    val birth: BirthInput?,
    val reason: String?,
) {
    /** The checked name, sex and birth date: [current] unless one is given, an age worked out on [today] in IST. */
    fun toIdentity(
        today: LocalDate,
        current: BirthDate,
    ): PatientIdentity = PatientIdentity(PatientName.of(fullName), sex, birth?.let { BirthDate.of(it, today) } ?: current)

    override fun toString(): String = "CorrectionForm"
}

/** Who a patient is, as far as ranges and reports go: what a correction changes (ADR-103). */
data class PatientIdentity(
    val name: PatientName,
    val sex: Sex,
    val birthDate: BirthDate,
) {
    /** Whether it says what [other] does: the name as entered, the sex, and the birth date with its precision. */
    fun says(other: PatientIdentity): Boolean = name.asEntered == other.name.asEntered && sex == other.sex && birthDate == other.birthDate

    /** Whether a result would be read differently for [other]: reference ranges go by sex and age. */
    fun differsClinicallyFrom(other: PatientIdentity): Boolean = sex != other.sex || birthDate.date != other.birthDate.date

    override fun toString(): String = "PatientIdentity"
}

/** The name, sex and birth date a record had before a correction, and the correction's reason (ADR-103). */
data class PatientCorrection(
    val id: UUID,
    val patientId: PatientId,
    val previous: PatientIdentity,
    val reason: String,
    val correctedAt: Instant,
    val correctedBy: UserId?,
)

/** The mobile numbers a record had before they were changed, in order, and the change's reason (ADR-140). */
data class ContactChange(
    val id: UUID,
    val patientId: PatientId,
    val previous: List<Contact>,
    val reason: String,
    val changedAt: Instant,
    val changedBy: UserId,
)

/** What a correction must give (ADR-103). */
internal object CorrectionTerms {
    const val MAX_REASON = 500
    const val REASON = "reason"

    /** [entered] trimmed, or the problem with it. */
    fun reason(entered: String?): String {
        val reason = entered?.trim().orEmpty()
        val problem =
            when {
                reason.isEmpty() -> "Required"
                reason.length > MAX_REASON -> "Size"
                else -> return reason
            }
        throw InvalidCorrection(listOf(FieldError(REASON, problem)))
    }
}

/** A correction that can't be made as asked, each reason at the field it concerns (ADR-103). */
internal class InvalidCorrection(
    errors: List<FieldError>,
) : InvalidInput("IDENTITY_CORRECTION_INVALID", "The record can't be corrected as asked", errors)

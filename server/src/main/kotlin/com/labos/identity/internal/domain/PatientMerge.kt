package com.labos.identity.internal.domain

import com.labos.identity.PatientId
import com.labos.platform.FieldError
import com.labos.platform.UserId
import java.time.Instant
import java.util.UUID
import kotlin.math.abs

/** One duplicate record merged into the record kept (ADR-059). */
@JvmInline
internal value class PatientMergeId(
    val value: UUID,
) {
    override fun toString(): String = value.toString()
}

/** A merge: which record was merged into which, why and by whom, and its undoing, if it was. */
internal data class PatientMerge(
    val id: PatientMergeId,
    val kept: PatientId,
    val merged: PatientId,
    val reason: String,
    val mergedAt: Instant,
    val mergedBy: UserId?,
    val undoing: MergeUndoing? = null,
) {
    val current: Boolean get() = undoing == null
}

/** Why and when a merge was undone, and by whom. */
internal data class MergeUndoing(
    val reason: String,
    val at: Instant,
    val by: UserId?,
)

/** What the lab admin asks to merge. */
internal data class MergeForm(
    val kept: PatientId,
    val merged: PatientId,
    val reason: String?,
)

/** What a merge, and its undoing, must give (ADR-059). */
internal object MergeTerms {
    const val MAX_REASON = 500

    /** [entered] trimmed, or null with the reason in [errors]. */
    fun reason(
        entered: String?,
        errors: MutableList<FieldError>,
    ): String? {
        val reason = entered?.trim().orEmpty()
        val problem =
            when {
                reason.isEmpty() -> "Required"
                reason.length > MAX_REASON -> "Size"
                else -> return reason
            }
        errors += FieldError(REASON, problem)
        return null
    }

    const val REASON = "reason"
}

/**
 * Whether two records could be of one person (ADR-103): a merge shows one person's results beside
 * the other's, so records that disagree on sex or birth date aren't merged until one is corrected.
 */
internal object MergeGuard {
    /** How far apart two birth years may be when either date was worked out from an age or a year. */
    private const val YEARS_APART = 1

    fun sameSexAndBirth(
        kept: PatientDetails,
        merged: PatientDetails,
    ): Boolean = kept.sex == merged.sex && sameBirth(kept.birthDate, merged.birthDate)

    /** The same date when both patients knew it; otherwise years at most one apart, since an age is given in whole years. */
    private fun sameBirth(
        one: BirthDate,
        other: BirthDate,
    ): Boolean =
        if (one.precision == BirthDatePrecision.EXACT && other.precision == BirthDatePrecision.EXACT) {
            one.date == other.date
        } else {
            abs(one.date.year - other.date.year) <= YEARS_APART
        }
}

package com.labos.identity.internal.domain

import com.labos.identity.PatientId
import com.labos.platform.FieldError
import com.labos.platform.UserId
import java.time.Instant
import java.util.UUID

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

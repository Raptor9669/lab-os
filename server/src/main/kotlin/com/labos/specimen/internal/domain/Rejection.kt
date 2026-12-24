package com.labos.specimen.internal.domain

import com.labos.platform.FieldError
import com.labos.specimen.SpecimenId
import java.util.UUID

/** Why the bench rejects a sample (plan §3.3, ADR-063). */
internal enum class RejectionReason(
    val code: String,
) {
    /** Unlabelled or mislabelled. */
    LABEL("label"),
    HAEMOLYSED("haemolysed"),
    CLOTTED("clotted"),

    /** Too little sample. */
    INSUFFICIENT("insufficient"),
    WRONG_TUBE("wrong-tube"),
    LEAKED("leaked"),

    /** Past its stability limit. */
    PAST_STABILITY("past-stability"),

    /** Lost or broken: the one reason for a sample the lab never received (ADR-145). */
    LOST("lost"),
    ;

    companion object {
        fun fromCode(code: String): RejectionReason = entries.first { it.code == code }
    }
}

/** Where a rejection's recollection task is: open until the sample is recollected or the task closed. */
internal enum class RecollectionStatus(
    val code: String,
) {
    OPEN("open"),
    RECOLLECTED("recollected"),
    CLOSED("closed"),
    ;

    companion object {
        fun fromCode(code: String): RecollectionStatus = entries.first { it.code == code }
    }
}

/** A sample as another sample names it: its ID, and its sample ID. */
internal data class SampleRef(
    val id: SpecimenId,
    val sampleId: SampleId,
)

/** A sample's rejection, and its recollection task (ADR-063). */
internal data class Rejection(
    val specimenId: SpecimenId,
    val reason: RejectionReason,
    val note: String?,
    val rejected: Step,
    val task: RecollectionStatus = RecollectionStatus.OPEN,
    /** The sample recollected for it, once recollected. */
    val recollectedAs: SampleRef? = null,
    /** Why the task was closed without a recollection, once closed. */
    val closingNote: String? = null,
    /** When the sample was recollected or the task closed, and by whom. */
    val settled: Step? = null,
    /** The message that asked the patient back, once sent (ADR-087). */
    val message: RecollectionMessage? = null,
) {
    fun recollected(
        sample: SampleRef,
        at: Step,
    ): Rejection = copy(task = RecollectionStatus.RECOLLECTED, recollectedAs = sample, settled = at)

    fun closed(
        note: String,
        at: Step,
    ): Rejection = copy(task = RecollectionStatus.CLOSED, closingNote = note, settled = at)
}

/** The one message a recollection task sends the patient, by [channel] (`sms` or `whatsapp`), as [messageId] (ADR-087). */
internal data class RecollectionMessage(
    val channel: String,
    val messageId: UUID,
    val sent: Step,
)

/** A note staff write about a rejection, trimmed: at most [MAX_LENGTH] characters, and never blank. */
internal object RejectionNote {
    const val MAX_LENGTH = 500

    /** [raw] trimmed, or null when absent and not [required]. */
    fun of(
        raw: String?,
        required: Boolean,
    ): String? {
        val note = raw?.trim()
        return when {
            note == null && !required -> null
            note.isNullOrEmpty() -> throw InvalidRejection(listOf(FieldError("note", if (required) "Required" else "Size")))
            note.length > MAX_LENGTH -> throw InvalidRejection(listOf(FieldError("note", "Size")))
            else -> note
        }
    }
}

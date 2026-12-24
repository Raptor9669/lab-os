package com.labos.orders.internal.domain

import com.labos.orders.OrderItemId
import com.labos.orders.VisitId
import com.labos.platform.FieldError
import com.labos.platform.SiteId
import com.labos.platform.StoredFile
import com.labos.platform.UserId
import java.time.Instant
import java.util.UUID

/** A lab the lab sends tests to (ADR-066). */
@JvmInline
internal value class ReferenceLabId(
    val value: UUID,
) {
    override fun toString(): String = value.toString()
}

@JvmInline
internal value class SendOutId(
    val value: UUID,
) {
    override fun toString(): String = value.toString()
}

/** A reference lab: its name, and optionally its city and NABL certificate number; retired once no longer used. */
internal data class ReferenceLab(
    val id: ReferenceLabId,
    val name: String,
    val city: String?,
    val accreditation: String?,
    val createdAt: Instant,
    val createdBy: UserId?,
    val retiredAt: Instant? = null,
    val retiredBy: UserId? = null,
) {
    /** How our report names it: its name, then its city. */
    val shownAs: String get() = listOfNotNull(name, city).joinToString(", ")
}

/** A new reference lab's details, trimmed and checked; a blank optional detail is none. */
@ConsistentCopyVisibility
internal data class ReferenceLabDetails private constructor(
    val name: String,
    val city: String?,
    val accreditation: String?,
) {
    companion object {
        const val MAX_NAME = 80
        const val MAX_CITY = 60
        const val MAX_ACCREDITATION = 40

        /** The details, or the fields that can't be accepted; [nameTaken] says whether a lab in use has the name. */
        fun of(
            name: String,
            city: String?,
            accreditation: String?,
            nameTaken: (String) -> Boolean,
        ): ReferenceLabDetails {
            val kept = name.trim()
            val keptCity = city?.trim()?.ifEmpty { null }
            val keptAccreditation = accreditation?.trim()?.ifEmpty { null }
            val errors =
                listOfNotNull(
                    when {
                        kept.isEmpty() -> FieldError("name", "Required")
                        kept.length > MAX_NAME -> FieldError("name", "Size")
                        nameTaken(kept) -> FieldError("name", "Taken")
                        else -> null
                    },
                    keptCity?.takeIf { it.length > MAX_CITY }?.let { FieldError("city", "Size") },
                    keptAccreditation?.takeIf { it.length > MAX_ACCREDITATION }?.let { FieldError("accreditation", "Size") },
                )
            if (errors.isNotEmpty()) throw InvalidReferenceLab(errors)
            return ReferenceLabDetails(kept, keptCity, keptAccreditation)
        }
    }
}

/** Whether a send-out is still out, its report came back, or the test came back undone (ADR-143). */
internal enum class SendOutStatus(
    val code: String,
) {
    SENT("sent"),
    RECEIVED("received"),
    RETURNED("returned"),
    ;

    companion object {
        fun fromCode(code: String): SendOutStatus = entries.first { it.code == code }
    }
}

/** The reference lab's report as recorded: where it is kept, what it is, and its report number. */
internal data class SendOutReport(
    val file: StoredFile,
    val type: PrescriptionType,
    val sizeBytes: Int,
    /** The file's SHA-256, in lower-case hex. */
    val sha256: String,
    val reference: String?,
    val receivedAt: Instant,
    val receivedBy: UserId?,
)

/** Why a test came back from its reference lab undone, or was taken back from the wrong one (ADR-143). */
internal data class SendOutReturn(
    val at: Instant,
    val by: UserId?,
    val reason: String,
)

/** A test sent to a reference lab, and the report it sent back, once it has, or why the test came back undone. */
internal data class SendOut(
    val id: SendOutId,
    val orderItemId: OrderItemId,
    val visitId: VisitId,
    val siteId: SiteId,
    val referenceLab: ReferenceLab,
    val note: String?,
    val dispatchedAt: Instant,
    val dispatchedBy: UserId?,
    val report: SendOutReport? = null,
    val returned: SendOutReturn? = null,
) {
    val status: SendOutStatus
        get() =
            when {
                returned != null -> SendOutStatus.RETURNED
                report != null -> SendOutStatus.RECEIVED
                else -> SendOutStatus.SENT
            }
}

/** What send-outs take (ADR-066). */
internal object SendOutTerms {
    const val MAX_NOTE = 200
    const val MAX_REFERENCE = 40
    val REASON = 3..200
    const val MAX_LISTED = 200

    /** [raw] trimmed, none when blank, or the reason it can't be a dispatch note. */
    fun note(raw: String?): String? {
        val kept = raw?.trim()?.ifEmpty { null } ?: return null
        if (kept.length > MAX_NOTE) throw InvalidSendOut(listOf(FieldError("note", "Size")))
        return kept
    }

    /** [raw] trimmed, or the reason it can't say why a test came back undone. */
    fun returnReason(raw: String): String {
        val kept = raw.trim()
        if (kept.length !in REASON) throw InvalidSendOutReturn(if (kept.isEmpty()) "Required" else "Size")
        return kept
    }

    /** [raw] trimmed, none when blank, or the reason it can't be a report number. */
    fun reference(raw: String?): String? {
        val kept = raw?.trim()?.ifEmpty { null } ?: return null
        if (kept.length > MAX_REFERENCE) throw InvalidSendOutReport("reference", "Size")
        return kept
    }

    /** [content]'s type, or the reason it can't be a reference lab's report. */
    fun typeOf(content: ByteArray): PrescriptionType {
        if (content.isEmpty()) throw InvalidSendOutReport("file", "Empty")
        if (content.size > PrescriptionTerms.MAX_BYTES) throw InvalidSendOutReport("file", "Size")
        return PrescriptionType.of(content) ?: throw InvalidSendOutReport("file", "Type")
    }
}

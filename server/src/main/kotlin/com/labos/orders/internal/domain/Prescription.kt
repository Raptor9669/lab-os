package com.labos.orders.internal.domain

import com.labos.orders.VisitId
import com.labos.platform.StoredFile
import com.labos.platform.UserId
import java.security.MessageDigest
import java.time.Instant
import java.util.HexFormat
import java.util.UUID

/** A photo or PDF of the prescription behind a visit (ADR-058). */
@JvmInline
internal value class PrescriptionId(
    val value: UUID,
) {
    override fun toString(): String = value.toString()
}

/** The kinds of file a prescription may be, each known by its first bytes, never by what the browser says. */
internal enum class PrescriptionType(
    val mediaType: String,
    val extension: String,
    private val signature: ByteArray,
) {
    JPEG("image/jpeg", "jpg", bytes(0xFF, 0xD8, 0xFF)),
    PNG("image/png", "png", bytes(0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)),
    PDF("application/pdf", "pdf", "%PDF-".toByteArray(Charsets.US_ASCII)),
    ;

    private fun begins(content: ByteArray): Boolean =
        content.size >= signature.size && signature.indices.all { content[it] == signature[it] }

    companion object {
        /** The type [content]'s bytes show, if it is one a prescription may be. */
        fun of(content: ByteArray): PrescriptionType? = entries.firstOrNull { it.begins(content) }

        fun fromMediaType(mediaType: String): PrescriptionType = entries.single { it.mediaType == mediaType }
    }
}

/** A prescription as kept: where its file is, what it is, and who attached it when. */
internal data class Prescription(
    val id: PrescriptionId,
    val visitId: VisitId,
    val file: StoredFile,
    val type: PrescriptionType,
    val sizeBytes: Int,
    /** The file's SHA-256, in lower-case hex. */
    val sha256: String,
    val attachedAt: Instant,
    val attachedBy: UserId?,
)

/** What a visit's prescriptions may be (ADR-058). */
internal object PrescriptionTerms {
    const val MAX_PER_VISIT = 5
    const val MAX_BYTES = 10 * 1024 * 1024

    /** [content]'s type, or the reason it can't be a prescription. */
    fun typeOf(content: ByteArray): PrescriptionType {
        if (content.isEmpty()) throw InvalidPrescription("Empty")
        if (content.size > MAX_BYTES) throw InvalidPrescription("Size")
        return PrescriptionType.of(content) ?: throw InvalidPrescription("Type")
    }

    fun sha256(content: ByteArray): String = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content))
}

private fun bytes(vararg values: Int): ByteArray = ByteArray(values.size) { values[it].toByte() }

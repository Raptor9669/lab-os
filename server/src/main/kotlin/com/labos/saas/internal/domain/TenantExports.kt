package com.labos.saas.internal.domain

import java.time.Duration
import java.time.Instant
import java.util.UUID

internal enum class ExportStatus(
    val code: String,
) {
    /** The task is building the zip. */
    PREPARING("preparing"),

    /** The zip can be downloaded until it expires. */
    READY("ready"),

    /** The zip couldn't be built; the lab admin may ask again. */
    FAILED("failed"),

    /** Its 7 days are over and its file is deleted. */
    EXPIRED("expired"),
    ;

    companion object {
        fun fromCode(code: String): ExportStatus = entries.first { it.code == code }
    }
}

/** A prepared export's zip, as the exports store keeps it. */
internal data class ExportFile(
    val name: String,
    val sizeBytes: Long,
    val sha256: ByteArray,
    /** The files in the zip, the manifest included. */
    val files: Int,
    /** The rows of all its tables and NDJSON files. */
    val rows: Long,
) {
    override fun equals(other: Any?): Boolean =
        other is ExportFile &&
            name == other.name &&
            sizeBytes == other.sizeBytes &&
            sha256.contentEquals(other.sha256) &&
            files == other.files &&
            rows == other.rows

    override fun hashCode(): Int = name.hashCode()
}

/**
 * A lab admin's request for the lab's whole record (guide §22.4, ADR-091): prepared by a task, then
 * ready to download for [AVAILABLE_FOR], then expired and deleted.
 */
internal data class TenantExport(
    val id: UUID,
    val requestedAt: Instant,
    val requestedBy: UUID,
    val status: ExportStatus,
    val file: ExportFile? = null,
    val readyAt: Instant? = null,
    val expiresAt: Instant? = null,
    val failedAt: Instant? = null,
    val expiredAt: Instant? = null,
) {
    init {
        require((status == ExportStatus.READY || status == ExportStatus.EXPIRED) == (file != null && readyAt != null && expiresAt != null))
        require((status == ExportStatus.FAILED) == (failedAt != null))
        require((status == ExportStatus.EXPIRED) == (expiredAt != null))
    }

    /** Ready at [now] with [file], until [AVAILABLE_FOR] from now. */
    fun ready(
        file: ExportFile,
        now: Instant,
    ): TenantExport {
        check(status == ExportStatus.PREPARING) { "Only an export being prepared becomes ready" }
        return copy(status = ExportStatus.READY, file = file, readyAt = now, expiresAt = now.plus(AVAILABLE_FOR))
    }

    fun failed(now: Instant): TenantExport {
        check(status == ExportStatus.PREPARING) { "Only an export being prepared fails" }
        return copy(status = ExportStatus.FAILED, failedAt = now)
    }

    fun expired(now: Instant): TenantExport {
        check(status == ExportStatus.READY) { "Only a ready export expires" }
        return copy(status = ExportStatus.EXPIRED, expiredAt = now)
    }

    /** Whether it can be downloaded at [now]: ready, and before its expiry, even if the task deleting it is late. */
    fun downloadableAt(now: Instant): Boolean = status == ExportStatus.READY && now.isBefore(expiresAt)

    /** Its status as the lab admin sees it at [now]: expired once its 7 days are over. */
    fun stateAt(now: Instant): ExportStatus = if (status == ExportStatus.READY && !downloadableAt(now)) ExportStatus.EXPIRED else status

    companion object {
        val AVAILABLE_FOR: Duration = Duration.ofDays(7)
    }
}

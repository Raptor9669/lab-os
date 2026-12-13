package com.labos.platform.internal.audit

import tools.jackson.databind.json.JsonMapper
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.time.Instant
import java.util.HexFormat
import java.util.UUID

/** One tenant's chain head at a moment, as written to write-once storage. */
internal data class AuditAnchor(
    val tenantId: UUID,
    val seq: Long,
    val hash: ByteArray,
    val anchoredAt: Instant,
) {
    override fun equals(other: Any?): Boolean =
        other is AuditAnchor &&
            tenantId == other.tenantId &&
            seq == other.seq &&
            hash.contentEquals(other.hash) &&
            anchoredAt == other.anchoredAt

    override fun hashCode(): Int = (tenantId.hashCode() * 31 + seq.hashCode()) * 31 + hash.contentHashCode()
}

/**
 * Write-once storage for daily anchors (implementation guide §6.6). An anchor, once written, can
 * never be changed or removed; writing the same anchor again is harmless.
 */
internal interface AuditAnchorStore {
    /** Writes [anchor] and returns where it went. Throws if a different anchor is already there. */
    fun write(anchor: AuditAnchor): String

    /** Reads the anchor at [location], or null if there is none. */
    fun read(location: String): AuditAnchor?
}

/**
 * Anchors as local files that are never overwritten, for development and tests. Production uses
 * S3 with Object Lock in compliance mode, which this store stands in for.
 */
internal class FileSystemAuditAnchorStore(
    private val directory: Path,
    private val mapper: JsonMapper,
) : AuditAnchorStore {
    override fun write(anchor: AuditAnchor): String {
        val relative = "${anchor.tenantId}/${anchor.seq.toString().padStart(SEQ_DIGITS, '0')}.json"
        val path = directory.resolve(relative)
        Files.createDirectories(path.parent)
        val bytes = mapper.writeValueAsBytes(AnchorDocument.of(anchor))
        try {
            Files.write(path, bytes, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)
            path.toFile().setReadOnly()
        } catch (_: FileAlreadyExistsException) {
            val existing = read(LOCATION_PREFIX + relative)
            check(existing != null && existing.seq == anchor.seq && existing.hash.contentEquals(anchor.hash)) {
                "A different anchor already exists for tenant ${anchor.tenantId} at seq ${anchor.seq}"
            }
        }
        return LOCATION_PREFIX + relative
    }

    override fun read(location: String): AuditAnchor? {
        require(location.startsWith(LOCATION_PREFIX)) { "Not a filesystem anchor location: $location" }
        val path = directory.resolve(location.removePrefix(LOCATION_PREFIX)).normalize()
        require(path.startsWith(directory.normalize())) { "Anchor location escapes the anchor folder" }
        if (!Files.exists(path)) return null
        return mapper.readValue(path.toFile(), AnchorDocument::class.java).toAnchor()
    }

    /** The JSON written for each anchor: plain, so anyone can read it without Lab OS. */
    internal data class AnchorDocument(
        val tenantId: UUID,
        val seq: Long,
        val hash: String,
        val anchoredAt: Instant,
    ) {
        fun toAnchor(): AuditAnchor = AuditAnchor(tenantId, seq, HexFormat.of().parseHex(hash), anchoredAt)

        companion object {
            fun of(anchor: AuditAnchor): AnchorDocument =
                AnchorDocument(anchor.tenantId, anchor.seq, HexFormat.of().formatHex(anchor.hash), anchor.anchoredAt)
        }
    }

    private companion object {
        const val LOCATION_PREFIX = "file:"
        const val SEQ_DIGITS = 19
    }
}

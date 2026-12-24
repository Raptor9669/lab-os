package com.labos.platform

import java.time.Instant

/**
 * Write-once files of the current tenant (implementation guide §22.3, ADR-048), such as signed
 * reports: once stored, a file is never changed or removed before its retention ends. Production
 * keeps them in S3 under Object Lock, encrypted with the tenant's key (guide §15.3).
 */
interface FileStore {
    /**
     * Stores [content] as [name] among the current tenant's [kind] of files, kept unchanged until
     * [retainUntil], and returns where it is. Storing the same bytes again under the same name is
     * harmless; other bytes are refused.
     */
    fun store(
        kind: FileKind,
        name: String,
        content: ByteArray,
        retainUntil: Instant,
    ): StoredFile

    /** [file]'s bytes. It must be the current tenant's. */
    fun read(file: StoredFile): ByteArray

    /**
     * Removes [file], whose retention has ended; one already gone is no error. Only the retention
     * engine calls it (ADR-115). Write-once storage refuses it before the date the file was stored until.
     */
    fun delete(file: StoredFile)
}

/** A kind of file, each kept in its own place: a lower-case word, such as `reports`. */
@JvmInline
value class FileKind(
    val value: String,
) {
    init {
        require(FORMAT.matches(value)) { "A kind of file is a lower-case word" }
    }

    private companion object {
        val FORMAT = Regex("^[a-z][a-z-]{0,31}$")
    }
}

/** Where a stored file is: its tenant, kind and name, as `<tenant>/<kind>/<name>`. */
@JvmInline
value class StoredFile(
    val key: String,
) {
    init {
        require(FORMAT.matches(key)) { "Not a stored file's key: $key" }
    }

    val tenantId: TenantId get() = TenantId(java.util.UUID.fromString(key.substringBefore('/')))

    companion object {
        private val FORMAT = Regex("^[0-9a-f-]{36}/[a-z][a-z-]{0,31}/[A-Za-z0-9][A-Za-z0-9._-]{0,127}$")

        fun of(
            tenantId: TenantId,
            kind: FileKind,
            name: String,
        ): StoredFile = StoredFile("${tenantId.value}/${kind.value}/$name")
    }
}

/** Other bytes are already stored under the name: a stored file never changes. */
class StoredFileConflict(
    file: StoredFile,
) : IllegalStateException("Other content is already stored as ${file.key}")

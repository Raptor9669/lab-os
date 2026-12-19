package com.labos.platform

import java.io.InputStream
import java.nio.file.Path

/**
 * One module's share of the tenant export (ADR-091): the tenant tables of its own [schema], as
 * CSV, less the [excludedTables] and [excludedColumns] it names, and whatever else it [write]s,
 * such as FHIR resources or files. A module declares one as a bean.
 */
open class TenantExportPart(
    /** The module's name, such as `identity`. */
    val module: String,
    /** The module's own schema. Only its tables with a `tenant_id` are exported. */
    val schema: String,
    /** Tables never exported: secrets, such as a keyset, or working state, such as request hashes. */
    val excludedTables: Set<String> = emptySet(),
    /**
     * Columns never exported, as `table.column`: secrets, such as a token's hash, and transient
     * working copies, such as a print job's data, whose content the export holds elsewhere.
     */
    val excludedColumns: Set<String> = emptySet(),
) {
    init {
        require(NAME.matches(module) && NAME.matches(schema)) { "A module and its schema are lower-case names" }
        require(excludedColumns.all { it.count { char -> char == '.' } == 1 }) { "An excluded column is named as table.column" }
    }

    /**
     * Writes the module's FHIR resources and files beyond its tables. It runs as the system in the
     * lab's tenant, inside the export's read-only transaction, so it sees what the tables show.
     */
    open fun write(archive: ExportArchive) = Unit

    private companion object {
        val NAME = Regex("^[a-z][a-z_]*$")
    }
}

/**
 * The zip a tenant export is written into (ADR-091). Each path is relative, with `/` between
 * folders, and is written once; the manifest records each file's SHA-256 and row count.
 */
interface ExportArchive {
    /**
     * Writes [rows] under [header] as RFC 4180 CSV, in UTF-8: an empty field for null, times in UTC
     * ISO 8601, binary values in hex and arrays as JSON.
     */
    fun csv(
        path: String,
        header: List<String>,
        rows: Sequence<List<Any?>>,
    )

    /** Writes [lines] as newline-delimited JSON, one JSON value a line, as FHIR Bulk Data does. */
    fun ndjson(
        path: String,
        lines: Sequence<String>,
    )

    /** Writes [content] as it is, such as a signed PDF. */
    fun file(
        path: String,
        content: ByteArray,
    )
}

/** Writes the current tenant's whole export, from every module's part, into a zip at a path (ADR-091). */
interface TenantExporter {
    /**
     * Writes the export of the current tenant to [target], in one read-only snapshot of its data.
     * Runs as the system in the tenant.
     */
    fun write(target: Path): ExportSummary
}

/** What an export holds: its files and their rows, for the record and the audit. */
data class ExportSummary(
    val files: Int,
    val rows: Long,
)

/**
 * Where tenant exports wait to be downloaded (ADR-091): files that are deleted when they expire,
 * unlike the write-once [FileStore]. Names are the current tenant's.
 */
interface ExportStore {
    /** Moves the finished export at [source] in as [name] of the current tenant, and returns its size in bytes. */
    fun put(
        name: String,
        source: Path,
    ): Long

    /** The current tenant's export [name], to stream; null once it is deleted. */
    fun open(name: String): InputStream?

    /** Deletes the current tenant's export [name], if it is there. */
    fun delete(name: String)
}

/** Writes [file] into the export at its [exportPath], and returns that path. */
fun ExportArchive.storedFile(
    files: FileStore,
    file: StoredFile,
): String {
    val path = file.exportPath
    file(path, files.read(file))
    return path
}

/** Where a stored file goes in the export: `files/<kind>/<name>`, as it is kept (ADR-091). */
val StoredFile.exportPath: String get() = "files/" + key.substringAfter('/')

package com.labos.platform.internal.export

import com.labos.platform.ExportArchive
import org.jooq.JSONB
import tools.jackson.databind.json.JsonMapper
import java.io.FilterOutputStream
import java.io.OutputStream
import java.io.OutputStreamWriter
import java.io.Writer
import java.math.BigDecimal
import java.security.DigestOutputStream
import java.security.MessageDigest
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.HexFormat
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** One file of an export, as the manifest lists it. [rows] is null for a file that isn't a table. */
internal data class ManifestEntry(
    val path: String,
    val sha256: String,
    val rows: Long?,
)

/**
 * Writes an export's files into [zip], one entry each, recording each file's SHA-256 and rows for
 * the manifest (ADR-091). Entries are streamed: no file is held in memory whole.
 */
internal class ZipExportArchive(
    private val zip: ZipOutputStream,
    private val mapper: JsonMapper,
) : ExportArchive {
    private val written = mutableListOf<ManifestEntry>()
    private val paths = HashSet<String>()

    val entries: List<ManifestEntry> get() = written.toList()

    override fun csv(
        path: String,
        header: List<String>,
        rows: Sequence<List<Any?>>,
    ) = entry(path) { out ->
        val writer = out.writer()
        writer.writeRow(header)
        var count = 0L
        rows.forEach { row ->
            check(row.size == header.size) { "A row of $path has ${row.size} values for ${header.size} columns" }
            writer.writeRow(row.map(::format))
            count++
        }
        writer.flush()
        count
    }

    override fun ndjson(
        path: String,
        lines: Sequence<String>,
    ) = entry(path) { out ->
        val writer = out.writer()
        var count = 0L
        lines.forEach { line ->
            require('\n' !in line && '\r' !in line) { "An NDJSON line of $path spans lines" }
            writer.write(line)
            writer.write("\n")
            count++
        }
        writer.flush()
        count
    }

    override fun file(
        path: String,
        content: ByteArray,
    ) = entry(path, counted = false) { out ->
        out.write(content)
        0L
    }

    /** Writes [text] as a file of its own, such as the README. */
    fun text(
        path: String,
        text: String,
    ) = file(path, text.toByteArray(Charsets.UTF_8))

    private fun entry(
        path: String,
        counted: Boolean = true,
        write: (OutputStream) -> Long,
    ) {
        require(PATH.matches(path) && ".." !in path) { "Not an export path: $path" }
        require(paths.add(path)) { "$path is written twice" }
        zip.putNextEntry(ZipEntry(path))
        val digest = MessageDigest.getInstance("SHA-256")
        val rows = KeptOpen(DigestOutputStream(zip, digest)).use(write)
        zip.closeEntry()
        written += ManifestEntry(path, HEX.formatHex(digest.digest()), rows.takeIf { counted })
    }

    private fun format(value: Any?): String =
        when (value) {
            null -> ""
            is String -> value
            is ByteArray -> HEX.formatHex(value)
            is OffsetDateTime -> value.withOffsetSameInstant(ZoneOffset.UTC).toInstant().toString()
            is Instant -> value.toString()
            is BigDecimal -> value.toPlainString()
            is JSONB -> value.data()
            is Array<*> -> mapper.writeValueAsString(value.map { it?.let(::format) })
            else -> value.toString()
        }

    private fun Writer.writeRow(values: List<String>) {
        values.forEachIndexed { index, value ->
            if (index > 0) write(",")
            write(quoted(value))
        }
        write("\r\n")
    }

    private fun quoted(value: String): String =
        if (value.any { it in QUOTED }) "\"" + value.replace("\"", "\"\"") + "\"" else value

    private fun OutputStream.writer(): Writer = OutputStreamWriter(this, Charsets.UTF_8)

    /** Lets a writer be closed without closing the zip it writes through. */
    private class KeptOpen(
        out: OutputStream,
    ) : FilterOutputStream(out) {
        override fun write(
            b: ByteArray,
            off: Int,
            len: Int,
        ) = out.write(b, off, len)

        override fun close() = flush()
    }

    private companion object {
        val HEX: HexFormat = HexFormat.of()

        /** The characters that make a CSV field quoted (RFC 4180). */
        val QUOTED = setOf(',', '"', '\n', '\r')
        val PATH = Regex("^[A-Za-z0-9][A-Za-z0-9._-]*(/[A-Za-z0-9][A-Za-z0-9._-]*)*$")
    }
}

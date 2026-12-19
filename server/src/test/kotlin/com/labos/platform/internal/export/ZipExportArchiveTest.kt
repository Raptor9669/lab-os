package com.labos.platform.internal.export

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import org.jooq.JSONB
import org.junit.jupiter.api.Test
import tools.jackson.databind.json.JsonMapper
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.math.BigDecimal
import java.security.MessageDigest
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.HexFormat
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** The export's zip: RFC 4180 CSV, values in plain forms, and each file's SHA-256 and rows for the manifest (ADR-091). */
internal class ZipExportArchiveTest {
    private val mapper = JsonMapper.builder().build()

    @Test
    fun `values are quoted and formatted as the README says, and each entry's hash and rows are recorded`() {
        val out = ByteArrayOutputStream()
        val entries =
            ZipOutputStream(out).use { zip ->
                val archive = ZipExportArchive(zip, mapper)
                archive.csv(
                    "csv/demo/sample.csv",
                    listOf("note", "at", "hash", "amount", "detail", "tags", "missing"),
                    sequenceOf(
                        listOf(
                            """Line one, "two"""" + LF + "three",
                            OffsetDateTime.of(2026, 12, 1, 15, 30, 0, 0, ZoneOffset.ofHoursMinutes(5, 30)),
                            byteArrayOf(0x0a, 0x1f),
                            BigDecimal("1E+3"),
                            JSONB.valueOf("{\"a\":1}"),
                            arrayOf("x", "y"),
                            null,
                        ),
                    ),
                )
                archive.ndjson("fhir/Patient.ndjson", sequenceOf("{}", "{}"))
                archive.entries
            }
        val files =
            ZipInputStream(ByteArrayInputStream(out.toByteArray())).use { zip ->
                generateSequence { zip.nextEntry }.associate { it.name to zip.readAllBytes() }
            }
        String(files.getValue("csv/demo/sample.csv")) shouldBe
            "note,at,hash,amount,detail,tags,missing" + CRLF +
            """"Line one, ""two""""" + LF + """three",2026-12-01T10:00:00Z,0a1f,1000,"{""a"":1}","[""x"",""y""]",""" + CRLF
        entries.map { it.path to it.rows } shouldBe listOf("csv/demo/sample.csv" to 1L, "fhir/Patient.ndjson" to 2L)
        entries.forEach { entry ->
            entry.sha256 shouldBe HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(files.getValue(entry.path)))
        }
    }

    @Test
    fun `a path outside the export, a path written twice and a line that spans lines are refused`() {
        ZipOutputStream(ByteArrayOutputStream()).use { zip ->
            val archive = ZipExportArchive(zip, mapper)
            shouldThrow<IllegalArgumentException> { archive.file("../escape.txt", ByteArray(1)) }
            shouldThrow<IllegalArgumentException> { archive.file("/root.txt", ByteArray(1)) }
            archive.file("files/a.txt", ByteArray(1))
            shouldThrow<IllegalArgumentException> { archive.file("files/a.txt", ByteArray(1)) }
            shouldThrow<IllegalArgumentException> { archive.ndjson("fhir/Bad.ndjson", sequenceOf("{\n}")) }
        }
    }

    private companion object {
        const val LF = "\n"
        const val CRLF = "\r\n"
    }
}

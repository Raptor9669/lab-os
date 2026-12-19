package com.labos.platform.internal.export

import com.labos.platform.ActorContext
import com.labos.platform.ActorType
import com.labos.platform.ExportSummary
import com.labos.platform.TenantContext
import com.labos.platform.TenantExportPart
import com.labos.platform.TenantExporter
import com.labos.platform.Tenants
import org.springframework.stereotype.Service
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.support.TransactionTemplate
import tools.jackson.databind.json.JsonMapper
import java.nio.file.Files
import java.nio.file.Path
import java.time.Clock
import java.util.zip.ZipOutputStream

/**
 * Writes the current tenant's export (ADR-091): the README, every module's part in module order,
 * then the manifest of every file's SHA-256 and rows. It reads in one read-only, repeatable-read
 * transaction, so the files agree with each other as of one moment.
 */
@Service
internal class DefaultTenantExporter(
    parts: List<TenantExportPart>,
    private val tables: TenantTableDump,
    private val tenants: Tenants,
    private val mapper: JsonMapper,
    private val clock: Clock,
    transactionManager: PlatformTransactionManager,
) : TenantExporter {
    private val parts = parts.sortedBy { it.module }
    private val snapshot =
        TransactionTemplate(transactionManager).apply {
            isReadOnly = true
            isolationLevel = TransactionDefinition.ISOLATION_REPEATABLE_READ
        }

    init {
        check(parts.map { it.module }.toSet().size == parts.size) { "A module has more than one export part" }
        check(parts.map { it.schema }.toSet().size == parts.size) { "Two export parts name the same schema" }
    }

    override fun write(target: Path): ExportSummary {
        check(ActorContext.current().type == ActorType.SYSTEM) { "An export is written by the system" }
        val tenant = checkNotNull(tenants.find(TenantContext.current())) { "The tenant exists" }
        val generatedAt = clock.instant()
        val entries =
            checkNotNull(
                snapshot.execute {
                    ZipOutputStream(Files.newOutputStream(target).buffered()).use { zip ->
                        val archive = ZipExportArchive(zip, mapper)
                        archive.text(README, readme(tenant.legalName))
                        parts.forEach { part ->
                            tables.write(part, archive)
                            part.write(archive)
                        }
                        val manifest =
                            mapOf(
                                "format" to FORMAT,
                                "organization" to mapOf("id" to tenant.id.value, "slug" to tenant.slug, "legalName" to tenant.legalName),
                                "generatedAt" to generatedAt.toString(),
                                "files" to archive.entries.map { mapOf("path" to it.path, "sha256" to it.sha256, "rows" to it.rows) },
                            )
                        archive.text(MANIFEST, mapper.writerWithDefaultPrettyPrinter().writeValueAsString(manifest))
                        archive.entries
                    }
                },
            )
        return ExportSummary(files = entries.size, rows = entries.sumOf { it.rows ?: 0L })
    }

    private fun readme(lab: String): String =
        """
        Export of $lab from Lab OS (format $FORMAT).

        manifest.json   Every file below, with its SHA-256 and, for tables, its row count.
        csv/            Every table of the lab's data, one folder per part of Lab OS: RFC 4180, UTF-8,
                        a header row; an empty field is null, times are UTC ISO 8601, binary values hex.
        fhir/           FHIR R4 resources in the Bulk Data format: one resource a line, by type.
        reports/        Every signed report version's PDF, named by its version's ID, as signed.
        audit/          The audit chain: chain.ndjson has every sealed event in order, with the exact
                        canonical JSON (RFC 8785) that was hashed. For each event,
                        hash = SHA-256(prevHash bytes followed by the canonical JSON's UTF-8 bytes),
                        prevHash is the hash of the event before it, and the first event has none.
                        anchors.csv lists the chain heads written each day to write-once storage.
        """.trimIndent() + "\n"

    private companion object {
        const val FORMAT = "labos-export-1"
        const val README = "README.txt"
        const val MANIFEST = "manifest.json"
    }
}

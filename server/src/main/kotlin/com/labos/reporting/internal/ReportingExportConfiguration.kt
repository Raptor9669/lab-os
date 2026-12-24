package com.labos.reporting.internal

import com.labos.integration.Fhir
import com.labos.integration.FhirDiagnosticReport
import com.labos.integration.FhirDocumentReference
import com.labos.orders.VisitId
import com.labos.orders.VisitSummary
import com.labos.orders.Visits
import com.labos.platform.ExportArchive
import com.labos.platform.FileStore
import com.labos.platform.StoredFile
import com.labos.platform.TenantExportPart
import com.labos.platform.exportPath
import com.labos.platform.storedFile
import com.labos.reporting.internal.db.jooq.Tables.REPORT
import com.labos.reporting.internal.db.jooq.Tables.REPORT_SETTINGS
import com.labos.reporting.internal.db.jooq.Tables.REPORT_VERSION
import com.labos.reporting.internal.domain.ReportVersionStatus
import org.jooq.DSLContext
import org.jooq.Record
import org.jooq.SelectField
import org.jooq.impl.DSL
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

/**
 * Reporting's share of the tenant export (ADR-091): its tables, less the hashes of delivery links
 * and codes and the documents of signing batches, which are working copies of what was signed; each
 * report with a signed version as a FHIR DiagnosticReport; each signed version as a
 * DocumentReference; every signed PDF, byte for byte as signed; and the lab's logo.
 */
internal class ReportingExportPart(
    private val dsl: DSLContext,
    private val fhir: Fhir,
    private val visits: Visits,
    private val files: FileStore,
) : TenantExportPart(
        module = "reporting",
        schema = "reporting",
        excludedColumns =
            setOf(
                "delivery.token_hash",
                "delivery.opening_hash",
                "delivery_code.code_hash",
                "sign_batch_item.document",
                "sign_batch_item.to_be_signed",
                "co_signing.document",
            ),
    ) {
    override fun write(archive: ExportArchive) {
        writeReports(archive)
        writeDocuments(archive)
        signedVersions(REPORT_VERSION.FILE_KEY).use { cursor ->
            cursor.forEach { archive.storedFile(files, StoredFile(it.get(REPORT_VERSION.FILE_KEY))) }
        }
        dsl
            .select(REPORT_SETTINGS.LOGO_FILE)
            .from(REPORT_SETTINGS)
            .where(REPORT_SETTINGS.LOGO_FILE.isNotNull)
            .fetchOne()
            ?.let { archive.storedFile(files, StoredFile(it.value1())) }
    }

    /** Each report's latest signed version, with whether a final version came before it. */
    private fun writeReports(archive: ExportArchive) {
        val earlier = REPORT_VERSION.`as`("earlier")
        val amended =
            DSL.field(
                DSL.exists(
                    DSL
                        .selectOne()
                        .from(earlier)
                        .where(earlier.REPORT_ID.eq(REPORT_VERSION.REPORT_ID))
                        .and(earlier.NUMBER.lt(REPORT_VERSION.NUMBER))
                        .and(earlier.INTERIM.isFalse)
                        .and(earlier.STATUS.ne(ReportVersionStatus.VOIDED.code)),
                ),
            )
        dsl
            .selectDistinct(
                REPORT_VERSION.REPORT_ID,
                REPORT.VISIT_ID,
                REPORT_VERSION.TEST_NAMES,
                REPORT_VERSION.STATUS,
                REPORT_VERSION.INTERIM,
                REPORT_VERSION.SIGNED_AT,
                REPORT_VERSION.FILE_KEY,
                amended,
            ).on(REPORT_VERSION.REPORT_ID)
            .from(REPORT_VERSION)
            .join(REPORT)
            .on(REPORT.ID.eq(REPORT_VERSION.REPORT_ID))
            .orderBy(REPORT_VERSION.REPORT_ID, REPORT_VERSION.NUMBER.desc())
            .fetchSize(BATCH)
            .fetchLazy()
            .use { cursor ->
                archive.ndjson(
                    "fhir/DiagnosticReport.ndjson",
                    cursor.iterator().asSequence().chunked(BATCH).flatMap { batch ->
                        val visitsById = visitsOf(batch)
                        batch.map { version ->
                            val visit = visitsById.getValue(VisitId(version.get(REPORT.VISIT_ID)))
                            fhir.diagnosticReport(
                                FhirDiagnosticReport(
                                    id = version.get(REPORT_VERSION.REPORT_ID),
                                    patientId = visit.patientId.value,
                                    visitNumber = visit.number,
                                    testNames = version.get(REPORT_VERSION.TEST_NAMES).joinToString(", "),
                                    status = statusOf(version, version.get(amended)),
                                    issued = version.get(REPORT_VERSION.SIGNED_AT).toInstant(),
                                    pdfPath = StoredFile(version.get(REPORT_VERSION.FILE_KEY)).exportPath,
                                ),
                            )
                        }
                    },
                )
            }
    }

    /** What FHIR calls the status of [version], the latest of its report. */
    private fun statusOf(
        version: Record,
        amended: Boolean,
    ): FhirDiagnosticReport.Status =
        when {
            version.get(REPORT_VERSION.STATUS) == ReportVersionStatus.VOIDED.code -> FhirDiagnosticReport.Status.ENTERED_IN_ERROR
            version.get(REPORT_VERSION.INTERIM) -> FhirDiagnosticReport.Status.PRELIMINARY
            amended -> FhirDiagnosticReport.Status.AMENDED
            else -> FhirDiagnosticReport.Status.FINAL
        }

    private fun writeDocuments(archive: ExportArchive) {
        signedVersions(
            REPORT_VERSION.ID,
            REPORT_VERSION.REPORT_ID,
            REPORT.VISIT_ID,
            REPORT_VERSION.STATUS,
            REPORT_VERSION.SIGNED_AT,
            REPORT_VERSION.TEST_NAMES,
            REPORT_VERSION.FILE_KEY,
            REPORT_VERSION.SIZE_BYTES,
        ).use { cursor ->
            archive.ndjson(
                "fhir/DocumentReference.ndjson",
                cursor.iterator().asSequence().chunked(BATCH).flatMap { batch ->
                    val visitsById = visitsOf(batch)
                    batch.map { version ->
                        fhir.documentReference(
                            FhirDocumentReference(
                                id = version.get(REPORT_VERSION.ID),
                                reportId = version.get(REPORT_VERSION.REPORT_ID),
                                patientId = visitsById.getValue(VisitId(version.get(REPORT.VISIT_ID))).patientId.value,
                                status =
                                    when (ReportVersionStatus.fromCode(version.get(REPORT_VERSION.STATUS))) {
                                        ReportVersionStatus.AUTHORISED -> FhirDocumentReference.Status.CURRENT
                                        ReportVersionStatus.SUPERSEDED -> FhirDocumentReference.Status.SUPERSEDED
                                        ReportVersionStatus.VOIDED -> FhirDocumentReference.Status.ENTERED_IN_ERROR
                                    },
                                signedAt = version.get(REPORT_VERSION.SIGNED_AT).toInstant(),
                                title = version.get(REPORT_VERSION.TEST_NAMES).joinToString(", "),
                                pdfPath = StoredFile(version.get(REPORT_VERSION.FILE_KEY)).exportPath,
                                sizeBytes = version.get(REPORT_VERSION.SIZE_BYTES).toLong(),
                            ),
                        )
                    }
                },
            )
        }
    }

    /** Every signed version, in report and version order, as a cursor of [fields]. */
    private fun signedVersions(vararg fields: SelectField<*>) =
        dsl
            .select(*fields)
            .from(REPORT_VERSION)
            .join(REPORT)
            .on(REPORT.ID.eq(REPORT_VERSION.REPORT_ID))
            .orderBy(REPORT_VERSION.REPORT_ID, REPORT_VERSION.NUMBER)
            .fetchSize(BATCH)
            .fetchLazy()

    private fun visitsOf(batch: List<Record>): Map<VisitId, VisitSummary> =
        visits.find(batch.map { VisitId(it.get(REPORT.VISIT_ID)) }.toSet()).also { found ->
            check(found.size == batch.map { it.get(REPORT.VISIT_ID) }.toSet().size) { "Every report's visit exists" }
        }

    private companion object {
        const val BATCH = 500
    }
}

@Configuration(proxyBeanMethods = false)
internal class ReportingExportConfiguration {
    @Bean
    fun reportingExportPart(
        dsl: DSLContext,
        fhir: Fhir,
        visits: Visits,
        files: FileStore,
    ): TenantExportPart = ReportingExportPart(dsl, fhir, visits, files)
}

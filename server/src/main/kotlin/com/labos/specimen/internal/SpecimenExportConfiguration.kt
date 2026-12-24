package com.labos.specimen.internal

import com.labos.integration.Fhir
import com.labos.integration.FhirSpecimen
import com.labos.orders.VisitId
import com.labos.orders.Visits
import com.labos.platform.ExportArchive
import com.labos.platform.TenantExportPart
import com.labos.specimen.internal.db.jooq.Tables.SPECIMEN_
import com.labos.specimen.internal.db.jooq.tables.records.SpecimenRecord
import com.labos.specimen.internal.domain.SpecimenStatus
import org.jooq.DSLContext
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import java.util.UUID

/**
 * Specimen's share of the tenant export (ADR-091): its tables, and each tube as a FHIR Specimen,
 * of the patient of its visit; an aliquot names the tube it was poured from as its parent.
 */
internal class SpecimenExportPart(
    private val dsl: DSLContext,
    private val fhir: Fhir,
    private val visits: Visits,
) : TenantExportPart(module = "specimen", schema = "specimen") {
    override fun write(archive: ExportArchive) {
        dsl.selectFrom(SPECIMEN_).orderBy(SPECIMEN_.ID).fetchSize(BATCH).fetchLazy().use { cursor ->
            archive.ndjson(
                "fhir/Specimen.ndjson",
                cursor.iterator().asSequence().chunked(BATCH).flatMap { batch ->
                    val patients = visits.find(batch.map { VisitId(it.visitId) }).mapValues { it.value.patientId.value }
                    batch.map { fhir.specimen(it.toFhir(patients[VisitId(it.visitId)])) }
                },
            )
        }
    }

    private fun SpecimenRecord.toFhir(patient: UUID?) =
        FhirSpecimen(
            id = id,
            sampleId = sampleId,
            patientId = patient,
            tube = tube,
            status = statusOf(status),
            collectedAt = collectedAt?.toInstant(),
            receivedAt = receivedAt?.toInstant(),
            parentId = aliquotOf,
        )

    /** A rejected tube is unsatisfactory; a disposed one, unavailable; the rest are available. */
    private fun statusOf(code: String): FhirSpecimen.Status =
        when (SpecimenStatus.fromCode(code)) {
            SpecimenStatus.REJECTED -> FhirSpecimen.Status.UNSATISFACTORY

            SpecimenStatus.DISPOSED -> FhirSpecimen.Status.UNAVAILABLE

            SpecimenStatus.LABELLED,
            SpecimenStatus.COLLECTED,
            SpecimenStatus.IN_TRANSIT,
            SpecimenStatus.RECEIVED,
            SpecimenStatus.ACCEPTED,
            SpecimenStatus.STORED,
            -> FhirSpecimen.Status.AVAILABLE
        }

    private companion object {
        const val BATCH = 500
    }
}

@Configuration(proxyBeanMethods = false)
internal class SpecimenExportConfiguration {
    @Bean
    fun specimenExportPart(
        dsl: DSLContext,
        fhir: Fhir,
        visits: Visits,
    ): TenantExportPart = SpecimenExportPart(dsl, fhir, visits)
}

package com.labos.results.internal

import com.labos.catalog.TestVersionDetails
import com.labos.catalog.TestVersionId
import com.labos.catalog.Tests
import com.labos.integration.Fhir
import com.labos.integration.FhirObservation
import com.labos.orders.VisitId
import com.labos.orders.Visits
import com.labos.platform.ExportArchive
import com.labos.platform.TenantExportPart
import com.labos.results.internal.db.jooq.Tables.RESULT
import com.labos.results.internal.db.jooq.Tables.RESULT_REVISION
import com.labos.results.internal.db.jooq.Tables.TEST_RESULT
import org.jooq.DSLContext
import org.jooq.Record
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import java.util.UUID

/**
 * Results' share of the tenant export (ADR-091): its tables, with every revision of every value
 * and the critical calls; and each parameter's current value as a FHIR Observation, final once its
 * test is validated. Values before then are exported too, as preliminary, so nothing entered is lost.
 */
internal class ResultsExportPart(
    private val dsl: DSLContext,
    private val fhir: Fhir,
    private val tests: Tests,
    private val visits: Visits,
) : TenantExportPart(module = "results", schema = "results") {
    override fun write(archive: ExportArchive) {
        val versions = HashMap<TestVersionId, TestVersionDetails>()
        dsl
            .select(
                RESULT.ID,
                RESULT.PARAMETER_CODE,
                TEST_RESULT.PATIENT_ID,
                TEST_RESULT.VISIT_ID,
                TEST_RESULT.SPECIMEN_ID,
                TEST_RESULT.ORDER_ITEM_ID,
                TEST_RESULT.TEST_VERSION_ID,
                TEST_RESULT.COLLECTED_AT,
                TEST_RESULT.VALIDATED_AT,
                RESULT_REVISION.REPORTED_VALUE,
                RESULT_REVISION.UNIT,
                RESULT_REVISION.FLAG,
                RESULT_REVISION.RANGE_LOW,
                RESULT_REVISION.RANGE_HIGH,
            ).from(RESULT)
            .join(TEST_RESULT)
            .on(TEST_RESULT.ID.eq(RESULT.TEST_RESULT_ID))
            .join(RESULT_REVISION)
            .on(RESULT_REVISION.RESULT_ID.eq(RESULT.ID).and(RESULT_REVISION.NUMBER.eq(RESULT.REVISION)))
            .orderBy(RESULT.ID)
            .fetchSize(BATCH)
            .fetchLazy()
            .use { cursor ->
                archive.ndjson(
                    "fhir/Observation.ndjson",
                    cursor.iterator().asSequence().chunked(BATCH).flatMap { batch ->
                        val missing = batch.map { TestVersionId(it.get(TEST_RESULT.TEST_VERSION_ID)) }.filterNot(versions::containsKey)
                        if (missing.isNotEmpty()) versions += tests.versions(missing.toSet())
                        val patients = patientsOfOlderResults(batch)
                        batch.map { fhir.observation(it.toFhir(versions, patients)) }
                    },
                )
            }
    }

    /**
     * The patients of results recorded before results kept their patient, by visit: those come
     * from the visit, as they did then.
     */
    private fun patientsOfOlderResults(batch: List<Record>): Map<UUID, UUID> {
        val visitIds = batch.filter { it.get(TEST_RESULT.PATIENT_ID) == null }.map { VisitId(it.get(TEST_RESULT.VISIT_ID)) }
        if (visitIds.isEmpty()) return emptyMap()
        return visits.find(visitIds.toSet()).entries.associate { (id, visit) -> id.value to visit.patientId.value }
    }

    private fun Record.toFhir(
        versions: Map<TestVersionId, TestVersionDetails>,
        patients: Map<UUID, UUID>,
    ): FhirObservation {
        val version = checkNotNull(versions[TestVersionId(get(TEST_RESULT.TEST_VERSION_ID))]) { "A result's test version exists" }
        val code = get(RESULT.PARAMETER_CODE)
        return FhirObservation(
            id = get(RESULT.ID),
            patientId =
                get(TEST_RESULT.PATIENT_ID)
                    ?: checkNotNull(patients[get(TEST_RESULT.VISIT_ID)]) { "A result's visit exists" },
            specimenId = get(TEST_RESULT.SPECIMEN_ID),
            serviceRequestId = get(TEST_RESULT.ORDER_ITEM_ID),
            testCode = version.testCode,
            code = code,
            name = version.parameters.firstOrNull { it.code == code }?.name ?: code,
            validated = get(TEST_RESULT.VALIDATED_AT) != null,
            value = get(RESULT_REVISION.REPORTED_VALUE),
            unit = get(RESULT_REVISION.UNIT),
            rangeLow = get(RESULT_REVISION.RANGE_LOW),
            rangeHigh = get(RESULT_REVISION.RANGE_HIGH),
            flag = get(RESULT_REVISION.FLAG),
            collectedAt = get(TEST_RESULT.COLLECTED_AT)?.toInstant(),
            validatedAt = get(TEST_RESULT.VALIDATED_AT)?.toInstant(),
        )
    }

    private companion object {
        const val BATCH = 500
    }
}

@Configuration(proxyBeanMethods = false)
internal class ResultsExportConfiguration {
    @Bean
    fun resultsExportPart(
        dsl: DSLContext,
        fhir: Fhir,
        tests: Tests,
        visits: Visits,
    ): TenantExportPart = ResultsExportPart(dsl, fhir, tests, visits)
}

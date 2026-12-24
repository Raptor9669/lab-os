package com.labos.identity.internal

import com.labos.identity.internal.db.jooq.Tables.PATIENT
import com.labos.identity.internal.db.jooq.Tables.PRACTITIONER
import com.labos.integration.Fhir
import com.labos.integration.FhirPatient
import com.labos.integration.FhirPractitioner
import com.labos.platform.ExportArchive
import com.labos.platform.TenantExportPart
import org.jooq.DSLContext
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

/**
 * Identity's share of the tenant export (ADR-091): its tables, less the name search tokens, which
 * are derived from the names and keyed to us; and every patient and practitioner as FHIR. A merged
 * patient is exported too, inactive, linked to the record it was merged into.
 */
internal class IdentityExportPart(
    private val dsl: DSLContext,
    private val fhir: Fhir,
) : TenantExportPart(
        module = "identity",
        schema = "identity",
        excludedTables = setOf("patient_name_token", "practitioner_name_token"),
    ) {
    override fun write(archive: ExportArchive) {
        dsl.selectFrom(PATIENT).orderBy(PATIENT.ID).fetchSize(FETCH_SIZE).fetchLazy().use { cursor ->
            archive.ndjson(
                "fhir/Patient.ndjson",
                cursor.iterator().asSequence().map { patient ->
                    fhir.patient(
                        FhirPatient(
                            id = patient.id,
                            number = patient.patientNumber,
                            labReference = patient.labReference,
                            name = patient.fullName,
                            sex = patient.sex,
                            birthDate = patient.birthDate,
                            birthYearOnly = patient.birthDatePrecision != EXACT,
                            addressLine = patient.addressLine,
                            pincode = patient.pincode,
                            email = patient.email,
                            abhaNumber = patient.abhaNumber,
                            abhaAddress = patient.abhaAddress,
                            mergedInto = patient.mergedInto,
                        ),
                    )
                },
            )
        }
        dsl.selectFrom(PRACTITIONER).orderBy(PRACTITIONER.ID).fetchSize(FETCH_SIZE).fetchLazy().use { cursor ->
            archive.ndjson(
                "fhir/Practitioner.ndjson",
                cursor.iterator().asSequence().map { practitioner ->
                    fhir.practitioner(
                        FhirPractitioner(
                            id = practitioner.id,
                            name = practitioner.fullName,
                            qualification = practitioner.qualification,
                            register = listOfNotNull(practitioner.registerKind, practitioner.registerState).joinToString(":"),
                            registrationNumber = practitioner.registrationNumber,
                            hprId = practitioner.hprId,
                            mobile = practitioner.mobile,
                        ),
                    )
                },
            )
        }
    }

    private companion object {
        const val FETCH_SIZE = 1_000
        const val EXACT = "exact"
    }
}

@Configuration(proxyBeanMethods = false)
internal class IdentityExportConfiguration {
    @Bean
    fun identityExportPart(
        dsl: DSLContext,
        fhir: Fhir,
    ): TenantExportPart = IdentityExportPart(dsl, fhir)
}

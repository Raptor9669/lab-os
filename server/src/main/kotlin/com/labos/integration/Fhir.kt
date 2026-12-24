package com.labos.integration

import tools.jackson.databind.json.JsonMapper
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/**
 * Maps the lab's records to FHIR R4 resources, each as one line of JSON for Bulk Data NDJSON
 * (implementation guide §7.4, ADR-004, ADR-091). Phase 1 writes base R4 without profiles: the NRCeS
 * profiles, and validating against them, come with ABDM in Phase 2. References use our IDs, as
 * `Patient/<id>`; identifiers our own numbers, under `urn:labos:` systems.
 */
class Fhir internal constructor(
    private val mapper: JsonMapper,
) {
    fun patient(patient: FhirPatient): String =
        line(
            "Patient",
            patient.id,
            "identifier" to
                listOfNotNull(
                    identifier("urn:labos:patient-number", patient.number),
                    patient.labReference?.let { identifier("urn:labos:lab-reference", it) },
                    patient.abhaNumber?.let { identifier("urn:labos:abha-number", it) },
                    patient.abhaAddress?.let { identifier("urn:labos:abha-address", it) },
                ),
            "active" to (patient.mergedInto == null),
            "name" to listOf(mapOf("text" to patient.name)),
            "telecom" to listOfNotNull(patient.email?.let { mapOf("system" to "email", "value" to it) }),
            "gender" to patient.sex,
            "birthDate" to patient.birthDate?.let { if (patient.birthYearOnly) it.year.toString() else it.toString() },
            "address" to
                listOfNotNull(
                    if (patient.addressLine == null && patient.pincode == null) {
                        null
                    } else {
                        mapOf("line" to listOfNotNull(patient.addressLine), "postalCode" to patient.pincode, "country" to "IN")
                    },
                ),
            "link" to listOfNotNull(patient.mergedInto?.let { mapOf("other" to reference("Patient", it), "type" to "replaced-by") }),
        )

    fun practitioner(practitioner: FhirPractitioner): String =
        line(
            "Practitioner",
            practitioner.id,
            "identifier" to
                listOfNotNull(
                    practitioner.registrationNumber?.let { identifier("urn:labos:register:${practitioner.register}", it) },
                    practitioner.hprId?.let { identifier("urn:labos:hpr-id", it) },
                ),
            "name" to listOf(mapOf("text" to practitioner.name)),
            "telecom" to listOfNotNull(practitioner.mobile?.let { mapOf("system" to "phone", "value" to it) }),
            "qualification" to listOfNotNull(practitioner.qualification?.let { mapOf("code" to mapOf("text" to it)) }),
        )

    fun organization(organization: FhirOrganization): String =
        line(
            "Organization",
            organization.id,
            "identifier" to listOf(identifier("urn:labos:lab", organization.slug)),
            "active" to true,
            "type" to listOf(coded(ORGANIZATION_TYPE, "prov", "Healthcare Provider")),
            "name" to organization.legalName,
            "alias" to listOf(organization.displayName).filter { it != organization.legalName },
        )

    fun location(location: FhirLocation): String =
        line(
            "Location",
            location.id,
            "identifier" to listOf(identifier("urn:labos:site-code", location.code)),
            "status" to if (location.open) "active" else "inactive",
            "name" to location.name,
            "address" to location.address?.let { mapOf("text" to it, "country" to "IN") },
            "managingOrganization" to reference("Organization", location.organizationId),
        )

    fun serviceRequest(request: FhirServiceRequest): String =
        line(
            "ServiceRequest",
            request.id,
            "requisition" to identifier("urn:labos:visit-number", request.visitNumber),
            "status" to request.status.code,
            "intent" to "order",
            "category" to listOf(coded(SNOMED, "108252007", "Laboratory procedure")),
            "priority" to if (request.urgent) "urgent" else "routine",
            "code" to
                mapOf(
                    "coding" to listOf(mapOf("system" to "urn:labos:test-code", "code" to request.testCode)),
                    "text" to request.testName,
                ),
            "subject" to reference("Patient", request.patientId),
            "authoredOn" to request.authoredOn.toString(),
            "requester" to request.requesterId?.let { reference("Practitioner", it) },
            "locationReference" to listOf(reference("Location", request.siteId)),
        )

    fun specimen(specimen: FhirSpecimen): String =
        line(
            "Specimen",
            specimen.id,
            "accessionIdentifier" to identifier("urn:labos:sample-id", specimen.sampleId),
            "status" to specimen.status.code,
            "type" to specimen.tube?.let { mapOf("text" to it) },
            "subject" to specimen.patientId?.let { reference("Patient", it) },
            "receivedTime" to specimen.receivedAt?.toString(),
            "parent" to listOfNotNull(specimen.parentId?.let { reference("Specimen", it) }),
            "collection" to specimen.collectedAt?.let { mapOf("collectedDateTime" to it.toString()) },
        )

    fun observation(observation: FhirObservation): String {
        val number = observation.value?.takeIf { observation.unit != null }?.toBigDecimalOrNull()
        return line(
            "Observation",
            observation.id,
            "basedOn" to listOfNotNull(observation.serviceRequestId?.let { reference("ServiceRequest", it) }),
            "status" to if (observation.validated) "final" else "preliminary",
            "category" to listOf(coded(OBSERVATION_CATEGORY, "laboratory", "Laboratory")),
            "code" to
                mapOf(
                    "coding" to listOf(mapOf("system" to "urn:labos:parameter-code:${observation.testCode}", "code" to observation.code)),
                    "text" to observation.name,
                ),
            "subject" to reference("Patient", observation.patientId),
            "effectiveDateTime" to observation.collectedAt?.toString(),
            "issued" to observation.validatedAt?.toString(),
            "valueQuantity" to
                number?.let {
                    mapOf("value" to it, "unit" to observation.unit, "system" to UCUM, "code" to observation.unit)
                },
            "valueString" to observation.value?.takeIf { number == null },
            "interpretation" to listOfNotNull(INTERPRETATIONS[observation.flag]?.let { (code, text) -> coded(INTERPRETATION, code, text) }),
            "specimen" to observation.specimenId?.let { reference("Specimen", it) },
            "referenceRange" to
                listOfNotNull(
                    if (observation.rangeLow == null && observation.rangeHigh == null) {
                        null
                    } else {
                        mapOf(
                            "low" to observation.rangeLow?.let { quantity(it, observation.unit) },
                            "high" to observation.rangeHigh?.let { quantity(it, observation.unit) },
                        )
                    },
                ),
        )
    }

    fun diagnosticReport(report: FhirDiagnosticReport): String =
        line(
            "DiagnosticReport",
            report.id,
            "identifier" to listOf(identifier("urn:labos:visit-number", report.visitNumber)),
            "status" to report.status.code,
            "category" to listOf(coded(V2_DIAGNOSTIC_SERVICE, "LAB", "Laboratory")),
            "code" to mapOf("text" to report.testNames),
            "subject" to reference("Patient", report.patientId),
            "issued" to report.issued.toString(),
            "presentedForm" to listOf(pdf(report.pdfPath, report.testNames)),
        )

    fun documentReference(document: FhirDocumentReference): String =
        line(
            "DocumentReference",
            document.id,
            "status" to document.status.code,
            "docStatus" to "final",
            "type" to coded(LOINC, "11502-2", "Laboratory report"),
            "subject" to reference("Patient", document.patientId),
            "date" to document.signedAt.toString(),
            "content" to listOf(mapOf("attachment" to pdf(document.pdfPath, document.title) + ("size" to document.sizeBytes))),
            "context" to mapOf("related" to listOf(reference("DiagnosticReport", document.reportId))),
        )

    private fun line(
        type: String,
        id: UUID,
        vararg elements: Pair<String, Any?>,
    ): String {
        val resource = linkedMapOf<String, Any?>("resourceType" to type, "id" to id.toString())
        elements.forEach { (name, value) -> resource[name] = value }
        return mapper.writeValueAsString(compact(resource))
    }

    /** Drops nulls and empty lists and maps, which FHIR forbids. */
    private fun compact(value: Any?): Any? =
        when (value) {
            is Map<*, *> -> value.mapValues { compact(it.value) }.filterValues { it != null }.takeIf { it.isNotEmpty() }
            is List<*> -> value.mapNotNull(::compact).takeIf { it.isNotEmpty() }
            is String -> value.takeIf { it.isNotEmpty() }
            else -> value
        }

    private fun reference(
        type: String,
        id: UUID,
    ) = mapOf("reference" to "$type/$id")

    private fun identifier(
        system: String,
        value: String,
    ) = mapOf("system" to system, "value" to value)

    private fun coded(
        system: String,
        code: String,
        display: String,
    ) = mapOf("coding" to listOf(mapOf("system" to system, "code" to code, "display" to display)))

    private fun quantity(
        value: BigDecimal,
        unit: String?,
    ) = mapOf("value" to value, "unit" to unit, "system" to unit?.let { UCUM }, "code" to unit)

    private fun pdf(
        path: String,
        title: String,
    ) = mapOf("contentType" to "application/pdf", "url" to path, "title" to title)

    private companion object {
        const val UCUM = "http://unitsofmeasure.org"
        const val LOINC = "http://loinc.org"
        const val SNOMED = "http://snomed.info/sct"
        const val ORGANIZATION_TYPE = "http://terminology.hl7.org/CodeSystem/organization-type"
        const val OBSERVATION_CATEGORY = "http://terminology.hl7.org/CodeSystem/observation-category"
        const val INTERPRETATION = "http://terminology.hl7.org/CodeSystem/v3-ObservationInterpretation"
        const val V2_DIAGNOSTIC_SERVICE = "http://terminology.hl7.org/CodeSystem/v2-0074"

        /** Our flags, as FHIR's interpretation codes; a flag about the value's form has none. */
        val INTERPRETATIONS =
            mapOf(
                "normal" to ("N" to "Normal"),
                "low" to ("L" to "Low"),
                "high" to ("H" to "High"),
                "critical-low" to ("LL" to "Critical low"),
                "critical-high" to ("HH" to "Critical high"),
                "abnormal" to ("A" to "Abnormal"),
            )
    }
}

data class FhirPatient(
    val id: UUID,
    val number: String,
    val labReference: String?,
    val name: String,
    /** `female`, `male` or `other`, as FHIR's administrative gender. */
    val sex: String,
    val birthDate: LocalDate?,
    /** Whether only the year is known, as for a birth year or an age the patient gave. */
    val birthYearOnly: Boolean,
    val addressLine: String?,
    val pincode: String?,
    val email: String?,
    /** As the patient gave them: not verified with ABDM (ADR-119). */
    val abhaNumber: String?,
    val abhaAddress: String?,
    val mergedInto: UUID?,
) {
    override fun toString(): String = "FhirPatient($id)"
}

data class FhirPractitioner(
    val id: UUID,
    val name: String,
    val qualification: String?,
    /** The register, as its kind and, for a state's council, its state: such as `medical:IN-HR`. */
    val register: String,
    val registrationNumber: String?,
    val hprId: String?,
    val mobile: String?,
) {
    override fun toString(): String = "FhirPractitioner($id)"
}

data class FhirOrganization(
    val id: UUID,
    val slug: String,
    val legalName: String,
    val displayName: String,
)

data class FhirLocation(
    val id: UUID,
    val organizationId: UUID,
    val code: String,
    val name: String,
    val open: Boolean,
    val address: String?,
)

data class FhirServiceRequest(
    val id: UUID,
    val patientId: UUID,
    val visitNumber: String,
    val siteId: UUID,
    val testCode: String,
    val testName: String,
    val status: Status,
    val urgent: Boolean,
    val authoredOn: Instant,
    val requesterId: UUID?,
) {
    enum class Status(
        val code: String,
    ) {
        ACTIVE("active"),
        COMPLETED("completed"),
        REVOKED("revoked"),
    }
}

data class FhirSpecimen(
    val id: UUID,
    val sampleId: String,
    val patientId: UUID?,
    val tube: String?,
    val status: Status,
    val collectedAt: Instant?,
    val receivedAt: Instant?,
    val parentId: UUID?,
) {
    enum class Status(
        val code: String,
    ) {
        AVAILABLE("available"),
        UNAVAILABLE("unavailable"),
        UNSATISFACTORY("unsatisfactory"),
    }
}

data class FhirObservation(
    val id: UUID,
    val patientId: UUID,
    val specimenId: UUID?,
    val serviceRequestId: UUID?,
    val testCode: String,
    /** The parameter's code within its test. */
    val code: String,
    val name: String,
    val validated: Boolean,
    val value: String?,
    /** The UCUM unit; null for a value reported as text. */
    val unit: String?,
    val rangeLow: BigDecimal?,
    val rangeHigh: BigDecimal?,
    val flag: String?,
    val collectedAt: Instant?,
    val validatedAt: Instant?,
) {
    override fun toString(): String = "FhirObservation($id)"
}

/**
 * A report with a signed version. It names its visit, as each of its tests' ServiceRequests does;
 * listing its Observations comes with the NRCeS report profile in Phase 2 (ADR-091).
 */
data class FhirDiagnosticReport(
    val id: UUID,
    val patientId: UUID,
    val visitNumber: String,
    val testNames: String,
    val status: Status,
    /** When its latest version was signed. */
    val issued: Instant,
    /** Its latest signed PDF's path in the export. */
    val pdfPath: String,
) {
    enum class Status(
        val code: String,
    ) {
        /** Its latest version is an interim report (ADR-076). */
        PRELIMINARY("preliminary"),
        FINAL("final"),

        /** A final version was signed before its latest one (ADR-073). */
        AMENDED("amended"),

        /** The lab voided it, and has signed none in its place (ADR-141). */
        ENTERED_IN_ERROR("entered-in-error"),
    }
}

data class FhirDocumentReference(
    val id: UUID,
    val reportId: UUID,
    val patientId: UUID,
    val status: Status,
    val signedAt: Instant,
    val title: String,
    val pdfPath: String,
    val sizeBytes: Long,
) {
    enum class Status(
        val code: String,
    ) {
        CURRENT("current"),
        SUPERSEDED("superseded"),

        /** The lab voided it (ADR-141). */
        ENTERED_IN_ERROR("entered-in-error"),
    }
}

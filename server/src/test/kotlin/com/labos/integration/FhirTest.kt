package com.labos.integration

import com.labos.testkit.Verifies
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldNotContain
import org.junit.jupiter.api.Test
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** The FHIR R4 mapping the tenant export writes (guide §7.4, ADR-091). Invented records only. */
internal class FhirTest {
    private val mapper = JsonMapper.builder().findAndAddModules().build()
    private val fhir = Fhir(mapper)

    @Test
    @Verifies("REQ-INTG-006")
    fun `a patient who gave a birth year has a year for a birth date, and a merged one points to the record kept`() {
        val kept = UUID.randomUUID()
        val line = fhir.patient(patient(birthYearOnly = true, mergedInto = kept))
        val resource = read(line)
        resource["resourceType"].asString() shouldBe "Patient"
        resource["birthDate"].asString() shouldBe "1984"
        resource["active"].asBoolean() shouldBe false
        resource["link"][0]["other"]["reference"].asString() shouldBe "Patient/$kept"
        resource["link"][0]["type"].asString() shouldBe "replaced-by"
        line shouldNotContain "null"
        line shouldNotContain "[]"
        line shouldNotContain "\n"
        read(fhir.patient(patient(birthYearOnly = false, mergedInto = null)))["birthDate"].asString() shouldBe "1984-06-01"
    }

    @Test
    @Verifies("REQ-INTG-006")
    fun `a measured value is a quantity in UCUM with its range and interpretation, and a text value a string`() {
        val measured = read(fhir.observation(observation(value = "9.8", unit = "g/dL", flag = "low", validated = true)))
        measured["status"].asString() shouldBe "final"
        measured["valueQuantity"]["value"].decimalValue() shouldBe BigDecimal("9.8")
        measured["valueQuantity"]["system"].asString() shouldBe "http://unitsofmeasure.org"
        measured["valueQuantity"]["code"].asString() shouldBe "g/dL"
        measured["referenceRange"][0]["low"]["value"].decimalValue() shouldBe BigDecimal("12.0")
        measured["interpretation"][0]["coding"][0]["code"].asString() shouldBe "L"
        measured.has("valueString") shouldBe false

        val text = read(fhir.observation(observation(value = "B Positive", unit = null, flag = null, validated = false)))
        text["status"].asString() shouldBe "preliminary"
        text["valueString"].asString() shouldBe "B Positive"
        text.has("valueQuantity") shouldBe false
        text.has("interpretation") shouldBe false
    }

    @Test
    @Verifies("REQ-INTG-006")
    fun `a report and its signed version refer to the patient and the PDF in the export`() {
        val patient = UUID.randomUUID()
        val report = UUID.randomUUID()
        val diagnostic =
            read(
                fhir.diagnosticReport(
                    FhirDiagnosticReport(
                        report,
                        patient,
                        "MAIN-261201-0001",
                        "Complete blood count",
                        FhirDiagnosticReport.Status.AMENDED,
                        Instant.parse("2026-12-01T10:00:00Z"),
                        "files/reports/a.pdf",
                    ),
                ),
            )
        diagnostic["status"].asString() shouldBe "amended"
        diagnostic["subject"]["reference"].asString() shouldBe "Patient/$patient"
        diagnostic["presentedForm"][0]["url"].asString() shouldBe "files/reports/a.pdf"
        val document =
            read(
                fhir.documentReference(
                    FhirDocumentReference(
                        UUID.randomUUID(),
                        report,
                        patient,
                        FhirDocumentReference.Status.SUPERSEDED,
                        Instant.parse("2026-12-01T10:00:00Z"),
                        "Complete blood count",
                        "files/reports/a.pdf",
                        PDF_SIZE,
                    ),
                ),
            )
        document["status"].asString() shouldBe "superseded"
        document["context"]["related"][0]["reference"].asString() shouldBe "DiagnosticReport/$report"
        document["content"][0]["attachment"]["size"].asLong() shouldBe PDF_SIZE
    }

    private fun read(line: String): JsonNode = mapper.readTree(line)

    private fun patient(
        birthYearOnly: Boolean,
        mergedInto: UUID?,
    ) = FhirPatient(
        id = UUID.randomUUID(),
        number = "P00000001",
        labReference = null,
        name = "Test Patient",
        sex = "female",
        birthDate = LocalDate.of(BIRTH_YEAR, 6, 1),
        birthYearOnly = birthYearOnly,
        addressLine = null,
        pincode = null,
        email = null,
        abhaNumber = null,
        abhaAddress = "invented@abdm",
        mergedInto = mergedInto,
    )

    private fun observation(
        value: String,
        unit: String?,
        flag: String?,
        validated: Boolean,
    ) = FhirObservation(
        id = UUID.randomUUID(),
        patientId = UUID.randomUUID(),
        specimenId = UUID.randomUUID(),
        serviceRequestId = UUID.randomUUID(),
        testCode = "CBC",
        code = "HB",
        name = "Haemoglobin",
        validated = validated,
        value = value,
        unit = unit,
        rangeLow = unit?.let { BigDecimal("12.0") },
        rangeHigh = unit?.let { BigDecimal("15.5") },
        flag = flag,
        collectedAt = Instant.parse("2026-12-01T08:00:00Z"),
        validatedAt = Instant.parse("2026-12-01T09:00:00Z").takeIf { validated },
    )

    private companion object {
        const val BIRTH_YEAR = 1984
        const val PDF_SIZE = 48_213L
    }
}

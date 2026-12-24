package com.labos.reporting.internal.domain

import com.labos.catalog.RangeSex
import com.labos.catalog.TestId
import com.labos.catalog.TestVersionDetails
import com.labos.catalog.TestVersionId
import com.labos.catalog.Tube
import com.labos.identity.BornBetween
import com.labos.identity.PatientId
import com.labos.identity.Sex
import com.labos.orders.OrderItemId
import com.labos.orders.VisitId
import com.labos.orders.VisitSummary
import com.labos.platform.Department
import com.labos.platform.EstablishmentRegistration
import com.labos.platform.LabDetails
import com.labos.platform.Paise
import com.labos.platform.RegistrationDocument
import com.labos.platform.RulePack
import com.labos.platform.SignatoryRules
import com.labos.platform.SiteDetails
import com.labos.platform.SiteId
import com.labos.platform.Subject
import com.labos.reporting.ReportId
import com.labos.results.ReportedValue
import com.labos.results.TestResultId
import com.labos.results.ValueFlag
import com.labos.results.VisitTestResult
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/**
 * A report's content for domain tests: an invented lab, patient and values, with placeholder
 * ranges, not a medical report. One test, a blood count in haematology, validated, with a low value.
 */
internal object ReportContentFixture {
    val SITE = SiteId(UUID.randomUUID())

    /** Fixture rules, not a rule-pack's: pathology signs haematology and clinical pathology, biochemistry its own. */
    val SIGNATORIES =
        SignatoryRules(
            mapOf(
                Subject.PATHOLOGY to setOf(Department.HAEMATOLOGY, Department.CLINICAL_PATHOLOGY),
                Subject.BIOCHEMISTRY to setOf(Department.BIOCHEMISTRY),
            ),
        )

    fun content(): ReportContent {
        val item =
            VisitSummary.Item(
                OrderItemId(UUID.randomUUID()),
                1,
                TestVersionId(UUID.randomUUID()),
                "CBC",
                "Complete blood count",
                Paise(45_000),
            )
        val visit = visit(item)
        val now = Instant.parse("2026-12-16T05:00:00Z")
        return ReportContent(
            report =
                Report(
                    ReportId(UUID.randomUUID()),
                    visit.id,
                    SITE,
                    ReportStatus.READY,
                    ReportProgress(1, 1, 1),
                    now,
                    null,
                    now,
                    now,
                    2,
                ),
            lab = LabDetails("fixture-diagnostics", "Fixture Diagnostics Private Limited", "Fixture Diagnostics"),
            site =
                SiteDetails(
                    id = SITE,
                    code = "MAIN",
                    name = "Fixture Diagnostics, Sector 14",
                    open = true,
                    address = "12 Fixture Road, Sector 14\nGurugram 122001",
                    registrationNumber = "FIX/0001",
                ),
            rules = rules(setOf(RegistrationDocument.REPORT, RegistrationDocument.BILL)),
            visit = visit,
            tests = listOf(ReportTest(item, version(item), Tube.EDTA, result(item))),
        )
    }

    private fun visit(item: VisitSummary.Item): VisitSummary =
        VisitSummary(
            id = VisitId(UUID.randomUUID()),
            siteId = SITE,
            number = "MAIN-2612-0001",
            patientId = PatientId(UUID.randomUUID()),
            patientNumber = "P-000001",
            patientName = "Fixture Patient",
            patientSex = Sex.FEMALE,
            patientBirthDate = LocalDate.of(1993, 6, 1),
            patientBirthDateApproximate = false,
            patientBorn = BornBetween.on(LocalDate.of(1993, 6, 1)),
            items = listOf(item),
        )

    private fun version(item: VisitSummary.Item): TestVersionDetails =
        TestVersionDetails(
            id = item.testVersionId,
            testId = TestId(UUID.randomUUID()),
            testCode = "CBC",
            name = "Complete blood count",
            department = Department.HAEMATOLOGY,
            method = "Fixture method",
            specimens = listOf("Blood specimen"),
            parameters =
                listOf(
                    parameter("HB", "Haemoglobin", "g/dL", 1, "12.0", "15.5"),
                    parameter("TLC", "Total leucocyte count", "10*3/uL", 2, "4.0", "11.0"),
                ),
        )

    private fun result(item: VisitSummary.Item): VisitTestResult =
        VisitTestResult(
            id = TestResultId(UUID.randomUUID()),
            orderItemId = item.id,
            testVersionId = item.testVersionId,
            sampleId = "2612160001",
            collectedAt = Instant.parse("2026-12-16T03:42:00Z"),
            receivedAt = Instant.parse("2026-12-16T04:12:00Z"),
            acceptedAt = Instant.parse("2026-12-16T04:12:00Z"),
            ageDays = 12_251,
            validatedAt = Instant.parse("2026-12-16T05:00:00Z"),
            validatedBy = null,
            values =
                listOf(
                    ReportedValue("HB", "9.8", "g/dL", ValueFlag.LOW, BigDecimal("12.0"), BigDecimal("15.5")),
                    ReportedValue("TLC", "7.50", "10*3/uL", ValueFlag.NORMAL, BigDecimal("4.0"), BigDecimal("11.0")),
                ),
        )

    fun rules(showOn: Set<RegistrationDocument>): RulePack =
        RulePack("in-xx", "2027.1", "Fixture state", EstablishmentRegistration("Fixture Act", "CE Registration No.", showOn), SIGNATORIES)

    private fun parameter(
        code: String,
        name: String,
        unit: String,
        decimals: Int,
        low: String,
        high: String,
    ) = TestVersionDetails.Parameter(
        code,
        name,
        unit,
        decimals,
        listOf(TestVersionDetails.Range(RangeSex.ANY, 0, null, BigDecimal(low), BigDecimal(high), "Placeholder")),
    )
}

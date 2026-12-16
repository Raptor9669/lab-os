package com.labos.reporting.internal.domain

import com.labos.catalog.RangeSex
import com.labos.catalog.TestId
import com.labos.catalog.TestVersionDetails
import com.labos.catalog.TestVersionId
import com.labos.catalog.Tube
import com.labos.identity.PatientId
import com.labos.identity.Sex
import com.labos.orders.OrderItemId
import com.labos.orders.VisitId
import com.labos.orders.VisitSummary
import com.labos.platform.EstablishmentRegistration
import com.labos.platform.LabDetails
import com.labos.platform.Paise
import com.labos.platform.RegistrationDocument
import com.labos.platform.RulePack
import com.labos.platform.SiteDetails
import com.labos.platform.SiteId
import com.labos.reporting.ReportId
import com.labos.results.ReportedValue
import com.labos.results.TestResultId
import com.labos.results.ValueFlag
import com.labos.results.VisitTestResult
import com.labos.testkit.Verifies
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/**
 * What a report's render model carries (plan §3.5, implementation guide §10.2): invented people,
 * values and placeholder ranges, not a medical report.
 */
@Verifies("REQ-REPT-003")
class ReportModelTest {
    @Test
    fun `it carries the lab, its registration, the patient, and each validated test with its sample and values`() {
        val model = ReportModel.of(content(), preview = false)

        model.template shouldBe ReportTemplate.GENERAL
        model.lab shouldBe
            ReportModel.Lab(
                name = "Fixture Diagnostics",
                legalName = "Fixture Diagnostics Private Limited",
                site = "Fixture Diagnostics, Sector 14",
                address = listOf("12 Fixture Road, Sector 14", "Gurugram 122001"),
                registration = "CE Registration No. FIX/0001",
            )
        model.patient shouldBe ReportModel.Patient("Fixture Patient", "P-000001", "33 years", "Female", "MAIN-2612-0001")
        model.tests.single().let { test ->
            test.name shouldBe "Complete blood count"
            test.method shouldBe "Fixture method"
            test.sample shouldBe "EDTA"
            test.sampleId shouldBe "2612160001"
            test.collectedAt shouldBe "16-12-2026 09:12"
            test.receivedAt shouldBe "16-12-2026 09:42"
            test.lines shouldContainExactly
                listOf(
                    ReportModel.Line("Haemoglobin", "9.8", "g/dL", "12.0–15.5", "L"),
                    ReportModel.Line("Total leucocyte count", "7.50", "10³/µL", "4.00–11.00", ""),
                )
            test.lines.map { it.outOfRange } shouldContainExactly listOf(true, false)
        }
        model.pending.shouldBeEmpty()
        model.preview shouldBe false
    }

    @Test
    fun `a draft lists the tests not yet validated, and shows none of their values`() {
        val content = content()
        val pending = content.tests.single().copy(result = content.tests.single().result?.copy(validatedAt = null, validatedBy = null))

        val model = ReportModel.of(content.copy(tests = listOf(pending)), preview = true)

        model.tests.shouldBeEmpty()
        model.pending shouldContainExactly listOf("Complete blood count")
        model.preview shouldBe true
    }

    @Test
    fun `the registration is printed only where the site's rule-pack requires it on reports, and the lab has given it`() {
        val content = content()
        val noLaw = content.copy(rules = content.rules.copy(establishmentRegistration = null))
        val billsOnly = content.copy(rules = rules(setOf(RegistrationDocument.BILL)))
        val notGiven = content.copy(site = content.site.copy(registrationNumber = null))

        ReportModel.of(noLaw, preview = true).lab.registration.shouldBeNull()
        ReportModel.of(billsOnly, preview = true).lab.registration.shouldBeNull()
        ReportModel.of(notGiven, preview = true).lab.registration.shouldBeNull()
        noLaw.missing.shouldBeEmpty()
        notGiven.missing shouldContainExactly listOf(MissingDetail.REGISTRATION_NUMBER)
        content.copy(site = content.site.copy(address = null)).missing shouldContainExactly listOf(MissingDetail.SITE_ADDRESS)
        ReportModel.of(content.copy(site = content.site.copy(address = null)), preview = true).lab.address.shouldBeEmpty()
    }

    @Test
    fun `a lab known by its legal name prints it once`() {
        val content = content()
        val sameName = content.copy(lab = content.lab.copy(displayName = content.lab.legalName))

        ReportModel.of(sameName, preview = true).lab.legalName.shouldBeNull()
    }

    private fun content(): ReportContent {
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
            report = Report(ReportId(UUID.randomUUID()), visit.id, SITE, ReportStatus.READY, ReportProgress(1, 1, 1), now, now, now, 2),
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
            items = listOf(item),
        )

    private fun version(item: VisitSummary.Item): TestVersionDetails =
        TestVersionDetails(
            id = item.testVersionId,
            testId = TestId(UUID.randomUUID()),
            testCode = "CBC",
            name = "Complete blood count",
            method = "Fixture method",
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

    private fun rules(showOn: Set<RegistrationDocument>): RulePack =
        RulePack("in-xx", "2027.1", "Fixture state", EstablishmentRegistration("Fixture Act", "CE Registration No.", showOn))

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

    private companion object {
        val SITE = SiteId(UUID.randomUUID())
    }
}

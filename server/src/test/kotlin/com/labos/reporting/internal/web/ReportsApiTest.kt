package com.labos.reporting.internal.web

import com.jayway.jsonpath.JsonPath
import com.labos.platform.StandardRole
import com.labos.reporting.internal.domain.ReportNotReady
import com.labos.test.IntegrationTest
import com.labos.test.ResultsLab
import com.labos.test.TestCatalog
import com.labos.test.TestInstruments
import com.labos.test.TestLabs
import com.labos.test.TestReports
import com.labos.test.TestResults
import com.labos.test.csrfToken
import com.labos.test.golden.RenderedPdf
import com.labos.testkit.Verifies
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import org.awaitility.Awaitility.await
import org.hamcrest.Matchers.contains
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.put
import org.springframework.test.web.servlet.request.RequestPostProcessor
import tools.jackson.databind.json.JsonMapper
import java.time.Duration
import java.util.UUID

/**
 * Each visit's report, from its first validated test to a preview (ADR-046). Invented patients and
 * values, placeholder ranges: not a medical report.
 */
@IntegrationTest
internal class ReportsApiTest
    @Autowired
    constructor(
        private val mvc: MockMvc,
        private val labs: TestLabs,
        private val instruments: TestInstruments,
        private val results: TestResults,
        private val reports: TestReports,
        private val json: JsonMapper,
    ) {
        @Test
        @Verifies("REQ-REPT-002", "REQ-ORDR-015")
        fun `a report whose every test was cancelled waits for no signatory, and holds up no one else's`() {
            val lab = reports.lab()
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val signatory = labs.staff(lab.tenant, StandardRole.SIGNATORY)
            val dead = reports.ready(lab, labs.patient(desk))
            labs.cancelTests(labs.staff(lab.tenant, StandardRole.LAB_ADMIN), dead.visitId)
            await().atMost(WAIT).untilAsserted {
                mvc.get("$REPORTS/${dead.id}") { with(signatory) }.andExpect { jsonPath("$.status") { value("cancelled") } }
            }

            val good = reports.ready(lab, labs.patient(desk))
            mvc.get("$REPORTS?status=ready") { with(signatory) }.andExpect {
                jsonPath("$.items[*].id") { value(contains(good.id.toString())) }
            }
            shouldThrow<ReportNotReady> { reports.prepare(lab, listOf(dead.id), interim = false) }
            reports.sign(lab, good.id)
            labs.audited(lab.tenant, "reporting.report").count { it == "reporting.report.cancelled" } shouldBe 1
        }

        @Test
        @Verifies("REQ-REPT-002", "REQ-RSLT-004")
        fun `a report with a critical value, or one that couldn't be measured, opens and shows its flag`() {
            val lab = reports.lab()
            val signatory = labs.staff(lab.tenant, StandardRole.SIGNATORY)
            val test = labs.pricedTest(lab.tenant, "CRIT", PRICE_PAISE, parameters = TestCatalog.CRITICAL_HAEMOGLOBIN)
            val patient = labs.patient(labs.staff(lab.tenant, StandardRole.FRONT_DESK))
            val critical = reports.ready(lab, patient, test, "CRIT", listOf("HB" to "6.0"))
            mvc.get("$REPORTS/${critical.id}") { with(signatory) }.andExpect {
                status { isOk() }
                jsonPath("$.tests[0].values[0].flag") { value("critical-low") }
            }

            val other = reports.lab()
            val tube = instruments.acceptedSample(other.tenant, other.cbc)
            val cbc = results.await(other.bench, tube.sampleId, count = 1).getValue("CBC")
            results.notMeasurable(other.bench, cbc, "HB", version = 1, why = "clotted").andExpect { status { isOk() } }
            results.enter(other.bench, cbc, "TLC", version = 2, value = "7.50").andExpect { status { isOk() } }
            results.validate(other.bench, cbc, version = 3).andExpect { status { isOk() } }
            val unread = reports.awaitReady(other)
            mvc.get("$REPORTS/${unread.id}") { with(labs.staff(other.tenant, StandardRole.SIGNATORY)) }.andExpect {
                status { isOk() }
                jsonPath("$.tests[0].values[0].flag") { value("not-measurable") }
            }
        }

        @Test
        @Verifies("REQ-REPT-002", "REQ-REPT-004")
        fun `a visit's report is a draft from its first validated test, and ready for a signatory once every test is`() {
            val lab = results.lab()
            val tube = instruments.acceptedSample(lab.tenant, lab.cbc, lab.abo)
            val tests = results.await(lab.bench, tube.sampleId, count = 2)
            val signatory = labs.staff(lab.tenant, StandardRole.SIGNATORY)
            validateCbc(lab, tests.getValue("CBC"))

            val report = awaitReport(signatory, "draft") { JsonPath.read<Int>(it, "$.items[0].validatedCount") == 1 }
            mvc.get("$REPORTS/$report") { with(signatory) }.andExpect {
                status { isOk() }
                jsonPath("$.status") { value("draft") }
                jsonPath("$.testCount") { value(2) }
                jsonPath("$.flaggedCount") { value(1) }
                jsonPath("$.readyAt") { doesNotExist() }
                jsonPath("$.patient.name") { value("Test Patient") }
                jsonPath("$.patient.sex") { value("female") }
                jsonPath("$.lab.siteName") { exists() }
                jsonPath("$.lab.registration.label") { value("CE Registration No.") }
                jsonPath("$.lab.registration.number") { doesNotExist() }
                jsonPath("$.missing") { value(contains("site_address", "registration_number")) }
                jsonPath("$.tests[0].testCode") { value("CBC") }
                jsonPath("$.tests[0].validated") { value(true) }
                jsonPath("$.tests[0].tube") { value("edta") }
                jsonPath("$.tests[0].sampleId") { value(tube.sampleId) }
                jsonPath("$.tests[0].values[0].parameterCode") { value("HB") }
                jsonPath("$.tests[0].values[0].value") { value("9.8") }
                jsonPath("$.tests[0].values[0].flag") { value("low") }
                jsonPath("$.tests[0].values[0].range.low") { value("12.0") }
                jsonPath("$.tests[1].testCode") { value("ABO") }
                jsonPath("$.tests[1].validated") { value(false) }
                jsonPath("$.tests[1].values.length()") { value(0) }
            }
            mvc.get(REPORTS) { with(signatory) }.andExpect { jsonPath("$.items.length()") { value(0) } }

            val abo = tests.getValue("ABO")
            results.enter(lab.bench, abo, "ABO", version = 1, value = "B").andExpect { status { isOk() } }
            results.validate(lab.bench, abo, version = 2).andExpect { status { isOk() } }

            awaitReport(signatory, "ready") { JsonPath.read<List<String>>(it, "$.items[*].id") == listOf(report.toString()) }
            mvc.get(REPORTS) { with(signatory) }.andExpect {
                jsonPath("$.items[0].status") { value("ready") }
                jsonPath("$.items[0].validatedCount") { value(2) }
                jsonPath("$.items[0].flaggedCount") { value(1) }
                jsonPath("$.items[0].readyAt") { exists() }
                jsonPath("$.items[0].patientName") { value("Test Patient") }
            }
            mvc.get("$REPORTS?status=draft") { with(signatory) }.andExpect { jsonPath("$.items.length()") { value(0) } }
            mvc.get("$REPORTS/$report") { with(lab.bench) }.andExpect { jsonPath("$.tests[1].values[0].value") { value("B") } }

            mvc.get(REPORTS) { with(labs.staff(lab.tenant, StandardRole.FRONT_DESK)) }.andExpect { status { isForbidden() } }
            val elsewhere = labs.staff(lab.tenant, StandardRole.SIGNATORY, labs.addSite(lab.tenant, "SEC"))
            mvc.get(REPORTS) { with(elsewhere) }.andExpect { jsonPath("$.items.length()") { value(0) } }
            mvc.get("$REPORTS/$report") { with(elsewhere) }.andExpect { status { isNotFound() } }
            mvc.get("$REPORTS/$report") { with(labs.staff(labs.tenants.create(), StandardRole.SIGNATORY)) }.andExpect {
                status { isNotFound() }
            }
            mvc.get("$REPORTS/${UUID.randomUUID()}") { with(signatory) }.andExpect { status { isNotFound() } }
            labs.audited(lab.tenant, "reporting") shouldContainExactly listOf("reporting.report.drafted", "reporting.report.ready")
        }

        @Test
        @Verifies("REQ-REPT-031")
        fun `the queue lists an urgent visit's report first, and finds any report by its visit's number`() {
            val lab = results.lab()
            val signatory = labs.staff(lab.tenant, StandardRole.SIGNATORY)
            val routine = instruments.acceptedSample(lab.tenant, lab.cbc)
            validateCbc(lab, results.await(lab.bench, routine.sampleId, count = 1).getValue("CBC"))
            awaitReport(signatory, "ready") { true }
            val urgent = instruments.acceptedSample(lab.tenant, lab.cbc, lab.abo, priority = "urgent")
            val urgentTests = results.await(lab.bench, urgent.sampleId, count = 2)
            validateCbc(lab, urgentTests.getValue("CBC"))
            val draft = awaitReport(signatory, "draft") { true }

            val drafts = mvc.get("$REPORTS?status=draft") { with(signatory) }.andReturn().response.contentAsString
            val number = JsonPath.read<String>(drafts, "$.items[0].visitNumber")
            mvc.get("$REPORTS?visitNumber=${number.lowercase()}") { with(signatory) }.andExpect {
                status { isOk() }
                jsonPath("$.items.length()") { value(1) }
                jsonPath("$.items[0].id") { value(draft.toString()) }
                jsonPath("$.items[0].status") { value("draft") }
                jsonPath("$.items[0].urgent") { value(true) }
                jsonPath("$.more") { value(false) }
            }
            mvc.get("$REPORTS?visitNumber=MAIN-000000-0000") { with(signatory) }.andExpect { jsonPath("$.items.length()") { value(0) } }
            val elsewhere = labs.staff(lab.tenant, StandardRole.SIGNATORY, labs.addSite(lab.tenant, "SEC"))
            mvc.get("$REPORTS?visitNumber=$number") { with(elsewhere) }.andExpect { jsonPath("$.items.length()") { value(0) } }
            mvc.get("$REPORTS?visitNumber=$number") { with(labs.staff(labs.tenants.create(), StandardRole.SIGNATORY)) }.andExpect {
                jsonPath("$.items.length()") { value(0) }
            }

            val abo = urgentTests.getValue("ABO")
            results.enter(lab.bench, abo, "ABO", version = 1, value = "B").andExpect { status { isOk() } }
            results.validate(lab.bench, abo, version = 2).andExpect { status { isOk() } }
            awaitReport(signatory, "ready") { JsonPath.read<Int>(it, "$.items.length()") == 2 }
            mvc.get(REPORTS) { with(signatory) }.andExpect {
                jsonPath("$.items[0].id") { value(draft.toString()) }
                jsonPath("$.items[0].urgent") { value(true) }
                jsonPath("$.items[1].urgent") { doesNotExist() }
                jsonPath("$.more") { value(false) }
            }
        }

        @Test
        @Verifies("REQ-REPT-037", "REQ-CATL-019")
        fun `a report says what its sample was and when it was taken, the lab's comment on the test, and what its marks mean`() {
            val lab = results.lab()
            val test =
                labs.pricedTest(
                    lab.tenant,
                    "TIMED",
                    PRICE_PAISE,
                    timing = mapOf("moment" to "after-meal", "minutesAfter" to 90),
                    reportComment = mapOf("text" to "Placeholder comment.\nSecond line.", "source" to "Fixture guideline"),
                )
            val tube = instruments.acceptedSample(lab.tenant, test)
            val id = results.await(lab.bench, tube.sampleId, count = 1).getValue("TIMED")
            results.enter(lab.bench, id, "HB", version = 1, value = "9.8").andExpect { status { isOk() } }
            results.validate(lab.bench, id, version = 2).andExpect { status { isOk() } }
            val signatory = labs.staff(lab.tenant, StandardRole.SIGNATORY)
            val report = awaitReport(signatory, "ready") { JsonPath.read<Int>(it, "$.items.length()") == 1 }

            mvc.get("$REPORTS/$report") { with(signatory) }.andExpect {
                jsonPath("$.tests[0].sample") { value("Blood specimen (EDTA), 1 h 30 min after a meal") }
                jsonPath("$.tests[0].comment") { value("Placeholder comment.\nSecond line.") }
            }
            preview(signatory, report).text.let {
                it shouldContain "Sample: Blood specimen (EDTA), 1 h 30 min after a meal · Sample ID ${tube.sampleId}"
                it shouldContain "Comment: Placeholder comment.\nSecond line."
                it shouldContain "Flags: L below the reference interval."
                it shouldNotContain "Fixture guideline"
            }
        }

        @Test
        @Verifies("REQ-REPT-003", "REQ-REPT-005")
        fun `a preview renders the report through its template, as it stands, and every page says it is no report`() {
            val lab = results.lab()
            val tube = instruments.acceptedSample(lab.tenant, lab.cbc)
            validateCbc(lab, results.await(lab.bench, tube.sampleId, count = 1).getValue("CBC"))
            val signatory = labs.staff(lab.tenant, StandardRole.SIGNATORY)
            val report = awaitReport(signatory, "ready") { JsonPath.read<Int>(it, "$.items.length()") == 1 }

            val before = preview(signatory, report)
            before.pageTexts.size shouldBe 1
            before.text shouldContain "Preview: not a signed report Page 1 of 1"
            before.text shouldContain "Patient Test Patient"
            before.text shouldContain "Test CBC"
            before.text shouldContain "Sample: Blood specimen (EDTA) · Sample ID ${tube.sampleId}"
            before.text shouldContain "Parameter HB 9.8 L g/dL 12.0–15.5"
            before.text shouldContain "Parameter TLC 7.50 10³/µL 4.00–11.00"
            before.text shouldContain "End of report"
            before.text shouldNotContain "CE Registration No."

            giveSiteDetails(lab)

            mvc.get("$REPORTS/$report") { with(signatory) }.andExpect { jsonPath("$.missing.length()") { value(0) } }
            preview(signatory, report).text.let {
                it shouldContain "CE Registration No. HR/GGN/0001"
                it shouldContain "12 Fixture Road"
            }
            mvc.get("$REPORTS/$report/preview") { with(labs.staff(lab.tenant, StandardRole.FRONT_DESK)) }.andExpect {
                status { isForbidden() }
            }
        }

        @Test
        @Verifies("REQ-REPT-006")
        fun `a signatory at the report's site sees whether they may sign it, and every block in the way`() {
            val lab = results.lab()
            val tube = instruments.acceptedSample(lab.tenant, lab.cbc)
            validateCbc(lab, results.await(lab.bench, tube.sampleId, count = 1).getValue("CBC"))
            val unregistered = labs.staff(lab.tenant, StandardRole.SIGNATORY)
            val report = awaitReport(unregistered, "ready") { JsonPath.read<Int>(it, "$.items.length()") == 1 }

            mvc.get("$REPORTS/$report") { with(unregistered) }.andExpect {
                jsonPath("$.signing.eligible") { value(false) }
                jsonPath("$.signing.blocks[*].reason") {
                    value(contains("site_details_missing", "no_council_registration", "no_qualification"))
                }
            }
            mvc.get("$REPORTS/$report") { with(labs.registeredSignatory(lab.tenant, subject = "biochemistry")) }.andExpect {
                jsonPath("$.signing.blocks[*].reason") { value(contains("site_details_missing", "outside_subject")) }
                jsonPath("$.signing.blocks[1].testCode") { value("CBC") }
                jsonPath("$.signing.blocks[1].department") { value("haematology") }
            }

            giveSiteDetails(lab)
            mvc.get("$REPORTS/$report") { with(labs.registeredSignatory(lab.tenant)) }.andExpect {
                jsonPath("$.signing.eligible") { value(true) }
                jsonPath("$.signing.blocks.length()") { value(0) }
            }
            mvc.get("$REPORTS/$report") { with(labs.registeredSignatory(lab.tenant, validUntil = "2026-01-31")) }.andExpect {
                jsonPath("$.signing.blocks[*].reason") { value(contains("council_registration_expired")) }
            }
            mvc.get("$REPORTS/$report") { with(lab.bench) }.andExpect {
                status { isOk() }
                jsonPath("$.signing") { doesNotExist() }
            }
        }

        /** The lab admin gives [lab]'s site an invented address and registration number, from its first version. */
        private fun giveSiteDetails(lab: ResultsLab) {
            mvc
                .put("/api/v1/platform/sites/${lab.tenant.siteId.value}/details") {
                    with(labs.staff(lab.tenant, StandardRole.LAB_ADMIN))
                    with(csrfToken())
                    header("If-Match", "\"1\"")
                    contentType = MediaType.APPLICATION_JSON
                    content =
                        json.writeValueAsString(
                            mapOf("address" to "12 Fixture Road\nGurugram 122001", "registrationNumber" to "HR/GGN/0001"),
                        )
                }.andExpect { status { isOk() } }
        }

        /** [lab]'s bench enters a low haemoglobin and a normal count for CBC [test], and validates it. */
        private fun validateCbc(
            lab: ResultsLab,
            test: UUID,
        ) {
            results.enter(lab.bench, test, "HB", version = 1, value = "9.8").andExpect { status { isOk() } }
            results.enter(lab.bench, test, "TLC", version = 2, value = "7.50").andExpect { status { isOk() } }
            results.validate(lab.bench, test, version = 3).andExpect { status { isOk() } }
        }

        private fun awaitReport(
            staff: RequestPostProcessor,
            status: String,
            check: (String) -> Boolean,
        ): UUID {
            var body = ""
            await().atMost(WAIT).until {
                body = mvc.get("$REPORTS?status=$status") { with(staff) }.andReturn().response.contentAsString
                JsonPath.read<Int>(body, "$.items.length()") > 0 && check(body)
            }
            return UUID.fromString(JsonPath.read(body, "$.items[0].id"))
        }

        private fun preview(
            staff: RequestPostProcessor,
            report: UUID,
        ): RenderedPdf {
            val response =
                mvc
                    .get("$REPORTS/$report/preview") { with(staff) }
                    .andExpect {
                        status { isOk() }
                        content { contentType(MediaType.APPLICATION_PDF) }
                        header { string("Cache-Control", "no-store") }
                    }.andReturn()
                    .response
            return RenderedPdf.of(response.contentAsByteArray)
        }

        private companion object {
            const val REPORTS = "/api/v1/reporting/reports"
            const val PRICE_PAISE = 30_000L
            val WAIT: Duration = Duration.ofSeconds(10)
        }
    }

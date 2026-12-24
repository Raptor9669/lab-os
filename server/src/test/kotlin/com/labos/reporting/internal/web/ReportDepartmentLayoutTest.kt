package com.labos.reporting.internal.web

import com.jayway.jsonpath.JsonPath
import com.labos.platform.StandardRole
import com.labos.test.IntegrationTest
import com.labos.test.TestLabs
import com.labos.test.TestReports
import com.labos.test.csrfToken
import com.labos.test.golden.RenderedPdf
import com.labos.testkit.Verifies
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.put
import org.springframework.test.web.servlet.request.RequestPostProcessor
import java.util.UUID

/**
 * Laying reports out by department and by panel, and in display units (ADR-078, ADR-113, ADR-114). Invented patients and values,
 * placeholder ranges: not a medical report.
 */
@IntegrationTest
internal class ReportDepartmentLayoutTest
    @Autowired
    constructor(
        private val mvc: MockMvc,
        private val reports: TestReports,
        private val labs: TestLabs,
    ) {
        @Test
        @Verifies("REQ-REPT-019")
        fun `once the lab admin lays reports out by department, each department's tests print under its heading`() {
            val lab = reports.lab()
            val report = reports.ready(lab, labs.patient(labs.staff(lab.tenant, StandardRole.FRONT_DESK)))
            val admin = labs.staff(lab.tenant, StandardRole.LAB_ADMIN)
            val signatory = labs.staff(lab.tenant, StandardRole.SIGNATORY)

            mvc.get(SETTINGS) { with(admin) }.andExpect { jsonPath("$.departments") { value("together") } }
            preview(signatory, report.id).text shouldNotContain "HAEMATOLOGY"
            change(admin, version = 0, departments = "by-mood").andExpect { status { isBadRequest() } }
            change(admin, version = 0, departments = "headed").andExpect {
                status { isOk() }
                jsonPath("$.departments") { value("headed") }
            }

            preview(signatory, report.id).text shouldContain Regex("HAEMATOLOGY\\s+Test CBC")
            change(admin, version = 1, departments = "own-page").andExpect { jsonPath("$.departments") { value("own-page") } }
            preview(signatory, report.id).text shouldContain Regex("HAEMATOLOGY\\s+Test CBC")
        }

        @Test
        @Verifies("REQ-REPT-034")
        fun `a visit's panel heads its tests on the report`() {
            val lab = reports.lab()
            labs.panel(lab.tenant, "BLD", "Fixture blood panel", listOf(lab.cbc, lab.abo))
            val report = reports.draft(lab, labs.patient(labs.staff(lab.tenant, StandardRole.FRONT_DESK)))

            val text = preview(labs.staff(lab.tenant, StandardRole.SIGNATORY), report.id).text

            text shouldContain Regex("Fixture blood panel\\s+Test CBC")
        }

        @Test
        @Verifies("REQ-REPT-035", "REQ-CATL-016")
        fun `a count is kept in its own unit, and shown to staff and printed in the display unit its version has`() {
            val lab = reports.lab()
            val count =
                mapOf(
                    "code" to "PLT",
                    "name" to "Fixture count",
                    "baseTest" to "TLC",
                    "decimals" to 0,
                    "displayUnit" to "lakhs/cumm",
                    "ranges" to listOf(mapOf("sex" to "any", "ageFromDays" to 0, "low" to 150, "high" to 410, "source" to "Placeholder")),
                )
            val test = labs.pricedTest(lab.tenant, "PLATE", 20_000, parameters = listOf(count))
            val patient = labs.patient(labs.staff(lab.tenant, StandardRole.FRONT_DESK))
            val report = reports.ready(lab, patient, test, "PLATE", listOf("PLT" to "250"))
            val signatory = labs.staff(lab.tenant, StandardRole.SIGNATORY)

            val seen =
                mvc.get("$REPORTS/${report.id}") { with(signatory) }.andExpect {
                    status { isOk() }
                    jsonPath("$.tests[0].values[0].value") { value("2.50") }
                    jsonPath("$.tests[0].values[0].unit") { value("lakhs/cumm") }
                    jsonPath("$.tests[0].values[0].range.low") { value("1.50") }
                }
            val result = JsonPath.read<String>(seen.andReturn().response.contentAsString, "$.tests[0].testResultId")
            mvc.get("/api/v1/results/test-results/$result") { with(lab.bench) }.andExpect {
                status { isOk() }
                jsonPath("$.results[0].value.reportedValue") { value("250") }
                jsonPath("$.results[0].unit") { value("10*3/uL") }
                jsonPath("$.results[0].printed.value") { value("2.50") }
                jsonPath("$.results[0].printed.unit") { value("lakhs/cumm") }
            }
            preview(signatory, report.id).text shouldContain Regex("""Fixture count\s+2\.50\s+lakhs/cumm\s+1\.50–4\.10""")
        }

        private fun change(
            admin: RequestPostProcessor,
            version: Int,
            departments: String,
        ): ResultActionsDsl =
            mvc.put(SETTINGS) {
                with(admin)
                with(csrfToken())
                header("If-Match", "\"$version\"")
                contentType = MediaType.APPLICATION_JSON
                content = """{"earlierResults":0,"departments":"$departments"}"""
            }

        private fun preview(
            staff: RequestPostProcessor,
            report: UUID,
        ): RenderedPdf =
            RenderedPdf.of(
                mvc
                    .get("$REPORTS/$report/preview") { with(staff) }
                    .andExpect { status { isOk() } }
                    .andReturn()
                    .response.contentAsByteArray,
            )

        private companion object {
            const val SETTINGS = "/api/v1/reporting/report-settings"
            const val REPORTS = "/api/v1/reporting/reports"
        }
    }

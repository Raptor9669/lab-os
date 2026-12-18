package com.labos.reporting.internal.web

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
 * Laying reports out by department (REQ-REPT-019, ADR-078). Invented patients and values,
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

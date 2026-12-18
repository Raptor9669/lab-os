package com.labos.reporting.internal.web

import com.labos.platform.StandardRole
import com.labos.test.IntegrationTest
import com.labos.test.TestDatabase
import com.labos.test.TestLabs
import com.labos.test.TestReports
import com.labos.test.csrfToken
import com.labos.test.golden.RenderedPdf
import com.labos.testkit.Verifies
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.nulls.shouldNotBeNull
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
 * Cumulative reports (REQ-REPT-016, ADR-075): once the lab admin asks for them, a report shows the
 * patient's earlier results of each test beside the current one. Invented patients and values,
 * placeholder ranges: not a medical report.
 */
@IntegrationTest
internal class ReportCumulativeTest
    @Autowired
    constructor(
        private val mvc: MockMvc,
        private val reports: TestReports,
        private val labs: TestLabs,
    ) {
        @Test
        @Verifies("REQ-REPT-016")
        fun `once the lab admin asks for earlier results, a report shows the patient's earlier result of each test`() {
            val lab = reports.lab()
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val patient = labs.patient(desk)
            val first = reports.ready(lab, patient, values = listOf("HB" to "11.4", "TLC" to "6.20"))
            reports.sign(lab, first.id)
            val admin = labs.staff(lab.tenant, StandardRole.LAB_ADMIN)
            val signatory = labs.staff(lab.tenant, StandardRole.SIGNATORY)

            mvc.get(SETTINGS) { with(signatory) }.andExpect { status { isForbidden() } }
            mvc.get(SETTINGS) { with(admin) }.andExpect {
                status { isOk() }
                header { string("ETag", "\"0\"") }
                jsonPath("$.earlierResults") { value(0) }
            }
            change(admin, version = 0, earlierResults = 4).andExpect {
                status { isBadRequest() }
                jsonPath("$.code") { value("PLATFORM_INVALID_REQUEST") }
            }
            change(admin, version = 0, earlierResults = 2).andExpect {
                status { isOk() }
                header { string("ETag", "\"1\"") }
                jsonPath("$.earlierResults") { value(2) }
            }
            change(admin, version = 0, earlierResults = 1).andExpect { status { isPreconditionFailed() } }

            val second = reports.ready(lab, patient)
            preview(signatory, second.id).text.let {
                it shouldContain "Reference interval Earlier"
                it shouldContain "13.1 g/dL 12.0–15.5 11.4 L"
                it shouldContain "6.20"
            }
            val version = reports.sign(lab, second.id)
            configurationHashOf(version).shouldNotBeNull()
            val someoneElse = reports.ready(lab, labs.patient(desk))
            preview(signatory, someoneElse.id).text shouldNotContain "Earlier"
            labs.audited(lab.tenant, "reporting") shouldContain "reporting.report-settings.changed"
        }

        private fun change(
            admin: RequestPostProcessor,
            version: Int,
            earlierResults: Int,
        ): ResultActionsDsl =
            mvc.put(SETTINGS) {
                with(admin)
                with(csrfToken())
                header("If-Match", "\"$version\"")
                contentType = MediaType.APPLICATION_JSON
                content = """{"earlierResults":$earlierResults}"""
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

        private fun configurationHashOf(version: UUID): ByteArray? =
            TestDatabase.ownerConnection().use { connection ->
                connection.prepareStatement("select configuration_hash from reporting.report_version where id = ?").use { statement ->
                    statement.setObject(1, version)
                    statement.executeQuery().use { rows -> if (rows.next()) rows.getBytes(1) else null }
                }
            }

        private companion object {
            const val SETTINGS = "/api/v1/reporting/report-settings"
            const val REPORTS = "/api/v1/reporting/reports"
        }
    }

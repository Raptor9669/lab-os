package com.labos.reporting.internal.web

import com.jayway.jsonpath.JsonPath
import com.labos.platform.StandardRole
import com.labos.test.IntegrationTest
import com.labos.test.TestDatabase
import com.labos.test.TestLabs
import com.labos.test.TestReports
import com.labos.test.csrfToken
import com.labos.test.golden.RenderedPdf
import com.labos.testkit.Verifies
import io.kotest.matchers.shouldBe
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
 * Printing on pre-printed letterhead (REQ-REPT-018, ADR-077): once the lab admin gives the room its
 * letterhead takes, each signed version prints a copy for it, exactly as signed. Invented patients
 * and values, placeholder ranges: not a medical report.
 */
@IntegrationTest
internal class ReportLetterheadTest
    @Autowired
    constructor(
        private val mvc: MockMvc,
        private val reports: TestReports,
        private val labs: TestLabs,
    ) {
        @Test
        @Verifies("REQ-REPT-018")
        fun `once the lab gives its letterhead's margins, a signed version prints a copy for it exactly as signed`() {
            val lab = reports.lab()
            val report = reports.ready(lab, labs.patient(labs.staff(lab.tenant, StandardRole.FRONT_DESK)))
            val version = reports.sign(lab, report.id)
            val signatory = labs.staff(lab.tenant, StandardRole.SIGNATORY)
            val admin = labs.staff(lab.tenant, StandardRole.LAB_ADMIN)

            copy(signatory, report.id, version).andExpect {
                status { isConflict() }
                jsonPath("$.code") { value("REPORTING_LETTERHEAD_NOT_SET") }
            }
            letterheadCopyShown(signatory, report.id) shouldBe false
            change(admin, version = 0, letterhead = """{"topMm":10,"bottomMm":25}""").andExpect { status { isBadRequest() } }
            change(admin, version = 0, letterhead = """{"topMm":45,"bottomMm":25}""").andExpect {
                status { isOk() }
                jsonPath("$.letterhead.topMm") { value(45) }
                jsonPath("$.letterhead.bottomMm") { value(25) }
            }
            letterheadCopyShown(signatory, report.id) shouldBe true

            val pdf =
                copy(signatory, report.id, version)
                    .andExpect {
                        status { isOk() }
                        content { contentType(MediaType.APPLICATION_PDF) }
                        header { string("Cache-Control", "no-store, private") }
                    }.andReturn()
                    .response.contentAsByteArray
            RenderedPdf.of(pdf).text.let {
                it shouldContain "Printed on the lab's letterhead from its electronically signed report"
                it shouldContain "CE Registration No. HR/GGN/0001"
                it shouldContain "Dr Fixture Signatory"
                it shouldNotContain "Test Lab Private Limited"
            }

            forgetModel(version)
            copy(signatory, report.id, version).andExpect {
                status { isConflict() }
                jsonPath("$.code") { value("REPORTING_LETTERHEAD_COPY_UNAVAILABLE") }
            }
        }

        private fun copy(
            staff: RequestPostProcessor,
            report: UUID,
            version: UUID,
        ): ResultActionsDsl = mvc.get("$REPORTS/$report/versions/$version/letterhead-copy") { with(staff) }

        private fun letterheadCopyShown(
            staff: RequestPostProcessor,
            report: UUID,
        ): Boolean =
            JsonPath.read(
                mvc.get("$REPORTS/$report") { with(staff) }.andReturn().response.contentAsString,
                "$.versions[0].letterheadCopy",
            )

        private fun change(
            admin: RequestPostProcessor,
            version: Int,
            letterhead: String,
        ): ResultActionsDsl =
            mvc.put(SETTINGS) {
                with(admin)
                with(csrfToken())
                header("If-Match", "\"$version\"")
                contentType = MediaType.APPLICATION_JSON
                content = """{"earlierResults":0,"letterhead":$letterhead}"""
            }

        /** Stands in for a version signed before Lab OS kept what each version printed. */
        private fun forgetModel(version: UUID) {
            TestDatabase.ownerConnection().use { connection ->
                connection.prepareStatement("delete from reporting.report_version_model where version_id = ?").use { statement ->
                    statement.setObject(1, version)
                    statement.executeUpdate() shouldBe 1
                }
            }
        }

        private companion object {
            const val SETTINGS = "/api/v1/reporting/report-settings"
            const val REPORTS = "/api/v1/reporting/reports"
        }
    }

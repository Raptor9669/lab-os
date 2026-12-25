package com.labos.reporting.internal.web

import com.jayway.jsonpath.JsonPath
import com.labos.platform.StandardRole
import com.labos.reporting.internal.domain.CommentOutdated
import com.labos.reporting.internal.domain.SigningHelperNotConnected
import com.labos.test.IntegrationTest
import com.labos.test.ReadyReport
import com.labos.test.ResultsLab
import com.labos.test.TestLabs
import com.labos.test.TestReports
import com.labos.test.TestResults
import com.labos.test.csrfToken
import com.labos.test.golden.RenderedPdf
import com.labos.testkit.Verifies
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldContainAll
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.awaitility.Awaitility.await
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.delete
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.put
import org.springframework.test.web.servlet.request.RequestPostProcessor
import tools.jackson.databind.json.JsonMapper
import java.time.Duration
import java.util.UUID
import io.kotest.matchers.collections.shouldContain as shouldInclude

/** A signatory's comment on one patient's report (ADR-157). Invented patients, values and words: not medical advice. */
@IntegrationTest
internal class SignatoryCommentTest
    @Autowired
    constructor(
        private val mvc: MockMvc,
        private val labs: TestLabs,
        private val results: TestResults,
        private val reports: TestReports,
        private val json: JsonMapper,
    ) {
        @Test
        @Verifies("REQ-REPT-045")
        fun `the report prints a signatory's comment, and a signed one takes no other until it is amended`() {
            val lab = reports.lab()
            val signatory = labs.staff(lab.tenant, StandardRole.SIGNATORY)
            val report = reports.ready(lab, labs.patient(labs.staff(lab.tenant, StandardRole.FRONT_DESK)))

            write(lab.bench, report.id, COMMENT).andExpect { status { isForbidden() } }
            listOf("  " to "Required", "x".repeat(1001) to "Size").forEach { (text, code) ->
                write(signatory, report.id, text).andExpect {
                    status { isBadRequest() }
                    jsonPath("$.code") { value("REPORTING_COMMENT_INVALID") }
                    jsonPath("$.errors[0].code") { value(code) }
                }
            }
            write(signatory, report.id, " $COMMENT ").andExpect {
                status { isOk() }
                jsonPath("$.comment.text") { value(COMMENT) }
                jsonPath("$.comment.outdated") { doesNotExist() }
            }
            val version = reports.sign(lab, report.id)
            RenderedPdf.of(pdf(signatory, report.id, version)).text.let {
                it shouldContain "Signatory's comment"
                it shouldContain COMMENT
            }

            listOf(write(signatory, report.id, "Another"), remove(signatory, report.id)).forEach { refused ->
                refused.andExpect {
                    status { isConflict() }
                    jsonPath("$.code") { value("REPORTING_REPORT_NOT_COMMENTABLE") }
                }
            }
            post(signatory, "$REPORTS/${report.id}/amendment", mapOf("reason" to "Comment reworded", "testResultIds" to emptyList<UUID>()))
                .andExpect {
                    status { isOk() }
                    jsonPath("$.comment.text") { value(COMMENT) }
                }
            remove(signatory, report.id).andExpect {
                status { isOk() }
                jsonPath("$.comment") { doesNotExist() }
            }
            // The version signed with it no longer says what the report does, so the amendment goes on.
            callOff(signatory, report.id).andExpect {
                status { isConflict() }
                jsonPath("$.code") { value("REPORTING_AMENDMENT_CHANGED") }
            }
            labs.audited(lab.tenant, "reporting") shouldContainAll
                listOf("reporting.report.commented", "reporting.report.comment-removed")
        }

        @Test
        @Verifies("REQ-REPT-045")
        fun `a comment written before a test was validated is read again before the report is signed`() {
            val lab = reports.lab()
            val signatory = labs.staff(lab.tenant, StandardRole.SIGNATORY)
            val report = reports.ready(lab, labs.patient(labs.staff(lab.tenant, StandardRole.FRONT_DESK)))
            write(signatory, report.id, COMMENT).andExpect { status { isOk() } }

            validateAgain(lab, signatory, report)
            JsonPath.read<Boolean>(details(signatory, report.id), "$.comment.outdated") shouldBe true
            JsonPath.read<List<String>>(details(signatory, report.id), "$.signing.blocks[*].reason") shouldInclude "comment_outdated"
            shouldThrow<CommentOutdated> { reports.prepare(lab, listOf(report.id), interim = false) }

            // Saved again as it was, it has been read against the values as they are now.
            write(signatory, report.id, COMMENT).andExpect { jsonPath("$.comment.outdated") { doesNotExist() } }
            shouldThrow<SigningHelperNotConnected> { reports.prepare(lab, listOf(report.id), interim = false) }
        }

        @Test
        @Verifies("REQ-REPT-045")
        fun `a comment stays with its patient, not with a report voided or moved to another`() {
            val lab = reports.lab()
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val signatory = labs.staff(lab.tenant, StandardRole.SIGNATORY)
            val report = reports.ready(lab, labs.patient(desk))

            write(signatory, report.id, COMMENT).andExpect { status { isOk() } }
            post(
                signatory,
                "/api/v1/orders/visits/${report.visitId}/patient-moves",
                mapOf("patientId" to labs.patient(desk), "reason" to "Registered under the wrong patient"),
            ).andExpect { status { isCreated() } }
            JsonPath.read<Map<String, Any>>(details(signatory, report.id), "$").containsKey("comment") shouldBe false

            validateAgain(lab, signatory, report)
            write(signatory, report.id, COMMENT).andExpect { status { isOk() } }
            reports.sign(lab, report.id)
            post(signatory, "$REPORTS/${report.id}/voiding", mapOf("reason" to "Signed for the wrong patient")).andExpect {
                status { isOk() }
                jsonPath("$.comment") { doesNotExist() }
            }
        }

        /** Sends [report]'s one test back to the bench, validates it again, and waits until the report is ready. */
        private fun validateAgain(
            lab: ResultsLab,
            signatory: RequestPostProcessor,
            report: ReadyReport,
        ) {
            val test = UUID.fromString(JsonPath.read(details(signatory, report.id), "$.tests[0].testResultId"))
            post(signatory, "$REPORTS/${report.id}/test-returns", mapOf("reason" to "Read it again", "testResultIds" to listOf(test)))
                .andExpect { status { isOk() } }
            val version = JsonPath.read<Int>(results.awaitDetails(lab.bench, test) { "reopened" in it }, "$.version")
            results.validate(lab.bench, test, version = version).andExpect { status { isOk() } }
            await().atMost(WAIT).until { JsonPath.read<String>(details(signatory, report.id), "$.status") == "ready" }
        }

        private fun write(
            staff: RequestPostProcessor,
            report: UUID,
            text: String,
        ): ResultActionsDsl =
            mvc.put("$REPORTS/$report/comment") {
                with(staff)
                with(csrfToken())
                contentType = MediaType.APPLICATION_JSON
                content = json.writeValueAsString(mapOf("text" to text))
            }

        private fun remove(
            staff: RequestPostProcessor,
            report: UUID,
        ): ResultActionsDsl = delete(staff, "$REPORTS/$report/comment")

        private fun callOff(
            staff: RequestPostProcessor,
            report: UUID,
        ): ResultActionsDsl = delete(staff, "$REPORTS/$report/amendment")

        private fun delete(
            staff: RequestPostProcessor,
            path: String,
        ): ResultActionsDsl =
            mvc.delete(path) {
                with(staff)
                with(csrfToken())
            }

        private fun post(
            staff: RequestPostProcessor,
            path: String,
            body: Map<String, Any>,
        ): ResultActionsDsl =
            mvc.post(path) {
                with(staff)
                with(csrfToken())
                header("Idempotency-Key", UUID.randomUUID())
                contentType = MediaType.APPLICATION_JSON
                content = json.writeValueAsString(body)
            }

        private fun details(
            staff: RequestPostProcessor,
            report: UUID,
        ): String =
            mvc
                .get("$REPORTS/$report") { with(staff) }
                .andExpect { status { isOk() } }
                .andReturn()
                .response.contentAsString

        private fun pdf(
            staff: RequestPostProcessor,
            report: UUID,
            version: UUID,
        ): ByteArray =
            mvc
                .get("$REPORTS/$report/versions/$version/pdf") { with(staff) }
                .andExpect { status { isOk() } }
                .andReturn()
                .response.contentAsByteArray

        private companion object {
            const val REPORTS = "/api/v1/reporting/reports"
            const val COMMENT = "Fixture comment for this patient only"
            val WAIT: Duration = Duration.ofSeconds(10)
        }
    }

package com.labos.quality.internal.web

import com.jayway.jsonpath.JsonPath
import com.labos.astm.ControlText
import com.labos.astm.ResultLine
import com.labos.connect.AnalyzerMessageReceiver
import com.labos.connect.protocol.AnalyzerMessage
import com.labos.connect.protocol.HostQuery
import com.labos.platform.Actor
import com.labos.platform.ActorContext
import com.labos.platform.DeviceId
import com.labos.platform.IST
import com.labos.platform.StandardRole
import com.labos.platform.TenantContext
import com.labos.test.IntegrationTest
import com.labos.test.ResultsLab
import com.labos.test.TestDevices
import com.labos.test.TestInstruments
import com.labos.test.TestLabs
import com.labos.test.TestReports
import com.labos.test.TestResults
import com.labos.test.csrfToken
import com.labos.testkit.Verifies
import io.kotest.matchers.collections.shouldContainAll
import io.kotest.matchers.shouldBe
import org.hamcrest.Matchers.contains
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.put
import org.springframework.test.web.servlet.request.RequestPostProcessor
import org.springframework.transaction.support.TransactionTemplate
import tools.jackson.databind.json.JsonMapper
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/**
 * LIS verification (ADR-085): an analyzer's value followed from its message to the signed report.
 * Invented patients, values and placeholder ranges: not a medical report.
 */
@IntegrationTest
internal class LisVerificationApiTest
    @Autowired
    constructor(
        private val mvc: MockMvc,
        private val labs: TestLabs,
        private val devices: TestDevices,
        private val instruments: TestInstruments,
        private val results: TestResults,
        private val reports: TestReports,
        private val receiver: AnalyzerMessageReceiver,
        private val transactions: TransactionTemplate,
        private val json: JsonMapper,
    ) {
        @Test
        @Verifies("REQ-QUAL-009")
        fun `a verification follows each analyzer value to the signed report, and leaves out a value entered by hand`() {
            val lab = reports.lab()
            val quality = labs.staff(lab.tenant, StandardRole.QUALITY_MANAGER)
            signedFromAnalyzer(lab)

            val body =
                start(quality, lab, TODAY.minusMonths(6), TODAY)
                    .andExpect {
                        status { isCreated() }
                        jsonPath("$.verification.outcome") { value("too-few-tests") }
                        jsonPath("$.verification.testTypes") { value(1) }
                        jsonPath("$.verification.compared") { value(1) }
                        jsonPath("$.verification.mismatched") { value(0) }
                        jsonPath("$.values.length()") { value(1) }
                    }.andReturn()
                    .response.contentAsString
            JsonPath.read<String>(body, "$.values[0].parameterCode") shouldBe "HB"
            JsonPath.read<String>(body, "$.values[0].analyzerValue") shouldBe "9.8"
            JsonPath.read<String>(body, "$.values[0].analyzerUnits") shouldBe "g/dL"
            JsonPath.read<String>(body, "$.values[0].storedValue") shouldBe "9.8"
            JsonPath.read<String>(body, "$.values[0].printedValue") shouldBe "9.8"
            JsonPath.read<Int>(body, "$.values[0].reportVersion") shouldBe 1
            JsonPath.read<String>(body, "$.values[0].analyzer.name") shouldBe "Haematology 1"
            JsonPath.read<String>(body, "$.values[0].outcome") shouldBe "match"

            // A period before anything was validated finds nothing.
            start(quality, lab, TODAY.minusYears(1), TODAY.minusMonths(7)).andExpect {
                jsonPath("$.verification.testTypes") { value(0) }
                jsonPath("$.values.length()") { value(0) }
            }
            labs.audited(lab.tenant, "quality") shouldContainAll listOf("quality.lis-verification.run")
        }

        @Test
        @Verifies("REQ-QUAL-009")
        fun `a period is a year at most and ends by today, and only the quality manager or the lab admin runs one`() {
            val lab = reports.lab()
            val quality = labs.staff(lab.tenant, StandardRole.QUALITY_MANAGER)
            start(quality, lab, TODAY, TODAY.minusDays(1)).andExpect {
                status { isBadRequest() }
                jsonPath("$.code") { value("QUALITY_VERIFICATION_INVALID") }
                jsonPath("$.errors[*].code") { value(contains("Order")) }
            }
            start(quality, lab, TODAY.minusDays(366), TODAY).andExpect { jsonPath("$.errors[*].code") { value(contains("Size")) } }
            start(quality, lab, TODAY, TODAY.plusDays(1)).andExpect { jsonPath("$.errors[*].code") { value(contains("Future")) } }
            start(labs.staff(lab.tenant, StandardRole.SIGNATORY), lab, TODAY.minusDays(30), TODAY).andExpect {
                status { isForbidden() }
            }
            start(quality, lab, TODAY.minusDays(365), TODAY).andExpect { status { isCreated() } }
        }

        @Test
        @Verifies("REQ-QUAL-010")
        fun `a verification is reviewed once at the version seen, and the site shows when the next is due`() {
            val lab = reports.lab()
            val quality = labs.staff(lab.tenant, StandardRole.QUALITY_MANAGER)
            val id = id(start(quality, lab, TODAY.minusDays(30), TODAY).andExpect { status { isCreated() } })

            review(quality, id, version = 2, note = null).andExpect { status { isPreconditionFailed() } }
            review(quality, id, version = 1, note = "x".repeat(2001)).andExpect { jsonPath("$.errors[0].field") { value("note") } }
            review(labs.staff(lab.tenant, StandardRole.SIGNATORY), id, version = 1, note = null).andExpect { status { isForbidden() } }
            review(quality, id, version = 1, note = "Too few tests from analyzers in the period: rerun once more are interfaced.")
                .andExpect {
                    status { isOk() }
                    header { string("ETag", "\"2\"") }
                    jsonPath("$.verification.reviewedAt") { exists() }
                }
            review(quality, id, version = 2, note = null).andExpect {
                status { isConflict() }
                jsonPath("$.code") { value("QUALITY_VERIFICATION_REVIEWED") }
            }

            val signatory = labs.staff(lab.tenant, StandardRole.SIGNATORY)
            mvc.get(VERIFICATIONS) { with(signatory) }.andExpect {
                status { isOk() }
                jsonPath("$.items[0].id") { value(id.toString()) }
                jsonPath("$.sites[0].site.id") { value(lab.tenant.siteId.value.toString()) }
                // Only a run reviewed as passed sets when the next is due.
                jsonPath("$.sites[0].nextDue") { doesNotExist() }
            }
            mvc.get("$VERIFICATIONS/$id") { with(signatory) }.andExpect { header { string("ETag", "\"2\"") } }
            labs.audited(lab.tenant, "quality") shouldContainAll listOf("quality.lis-verification.reviewed")
        }

        @Test
        @Verifies("REQ-QUAL-009")
        fun `a sensitive test is never picked`() {
            val lab = reports.lab(sensitive = true)
            signedFromAnalyzer(lab)

            start(labs.staff(lab.tenant, StandardRole.QUALITY_MANAGER), lab, TODAY.minusDays(30), TODAY).andExpect {
                jsonPath("$.values.length()") { value(0) }
            }
        }

        /** A CBC whose haemoglobin came from [lab]'s analyzer and whose leucocyte count was entered by hand, validated and signed. */
        private fun signedFromAnalyzer(lab: ResultsLab) {
            val admin = labs.staff(lab.tenant, StandardRole.LAB_ADMIN)
            val signatory = labs.staff(lab.tenant, StandardRole.SIGNATORY)
            val agent = devices.agent(lab.tenant, admin)
            val analyzer = instruments.analyzer(admin, agent.deviceId)
            instruments.approvedMapping(admin, signatory, analyzer, "HGB", lab.cbc, parameter = "HB")
            instruments.approveInterface(signatory, analyzer)
            val tube = instruments.acceptedSample(lab.tenant, lab.cbc)
            val cbc = results.await(lab.bench, tube.sampleId, count = 1).getValue("CBC")
            instruments.awaitAccepted(tube)

            val line = ResultLine(1, tube.sampleId, "HGB", "9.8", "g/dL", "", "L", "F", "20261216093000", "", false)
            val message =
                AnalyzerMessage.of(
                    analyzer,
                    Instant.now(),
                    ControlText.read(FRAMES),
                    listOf(line),
                    listOf(HostQuery(2, tube.sampleId, emptyList())),
                )
            TenantContext.runAs(lab.tenant.tenantId) {
                ActorContext.runAs(Actor.device(DeviceId(agent.deviceId), lab.tenant.siteId)) {
                    transactions.executeWithoutResult { receiver.received(DeviceId(agent.deviceId), UUID.randomUUID(), message) }
                }
            }
            val details = results.awaitDetails(lab.bench, cbc) { JsonPath.read<Int>(it, "$.values") == 1 }
            val version = JsonPath.read<Int>(details, "$.version")
            results.enter(lab.bench, cbc, "TLC", version = version, value = "7.50").andExpect { status { isOk() } }
            results.validate(lab.bench, cbc, version = version + 1).andExpect { status { isOk() } }
            reports.sign(lab, reports.awaitReady(lab).id)
        }

        private fun start(
            staff: RequestPostProcessor,
            lab: ResultsLab,
            from: LocalDate,
            until: LocalDate,
        ): ResultActionsDsl =
            mvc.post(VERIFICATIONS) {
                with(staff)
                with(csrfToken())
                header("Idempotency-Key", UUID.randomUUID().toString())
                contentType = MediaType.APPLICATION_JSON
                content = json.writeValueAsString(mapOf("siteId" to lab.tenant.siteId.value, "from" to from, "until" to until))
            }

        private fun review(
            staff: RequestPostProcessor,
            id: UUID,
            version: Int,
            note: String?,
        ): ResultActionsDsl =
            mvc.put("$VERIFICATIONS/$id/review") {
                with(staff)
                with(csrfToken())
                header("If-Match", "\"$version\"")
                contentType = MediaType.APPLICATION_JSON
                content = json.writeValueAsString(mapOf("note" to note))
            }

        private fun id(result: ResultActionsDsl): UUID =
            UUID.fromString(JsonPath.read(result.andReturn().response.contentAsString, "$.verification.id"))

        private companion object {
            const val VERIFICATIONS = "/api/v1/quality/lis-verifications"
            const val FRAMES = "<ENQ><STX>1H|\\^&|||Synthetic<CR><ETX>3C<CR><LF><EOT>"
            val TODAY: LocalDate = LocalDate.now(IST)
        }
    }

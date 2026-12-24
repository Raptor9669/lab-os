package com.labos.results.internal.web

import com.jayway.jsonpath.JsonPath
import com.labos.platform.StandardRole
import com.labos.test.IntegrationTest
import com.labos.test.TestInstruments
import com.labos.test.TestLabs
import com.labos.test.TestResults
import com.labos.test.TestResults.Companion.TEST_RESULTS
import com.labos.test.csrfToken
import com.labos.testkit.Verifies
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import org.awaitility.Awaitility.await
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
import tools.jackson.databind.json.JsonMapper
import java.time.Duration
import java.util.UUID

/** Rejecting a sample after it was accepted (ADR-102). Invented samples and values, placeholder ranges. */
@IntegrationTest
internal class RejectedSampleTest
    @Autowired
    constructor(
        private val mvc: MockMvc,
        private val labs: TestLabs,
        private val instruments: TestInstruments,
        private val results: TestResults,
        private val json: JsonMapper,
    ) {
        @Test
        @Verifies("REQ-SPEC-016")
        fun `an accepted sample is rejected while its tests are at the bench, its work set aside, and the recollected one starts afresh`() {
            val lab = results.lab()
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val tube = instruments.acceptedSample(lab.tenant, lab.cbc, lab.abo)
            val tests = results.await(lab.bench, tube.sampleId, count = 2)
            val cbc = tests.getValue("CBC")
            val abo = tests.getValue("ABO")
            val visit = UUID.fromString(JsonPath.read(details(lab.bench, cbc), "$.visitId"))
            results.enter(lab.bench, cbc, "HB", version = 1, value = "13.1").andExpect { status { isOk() } }
            results.enter(lab.bench, abo, "ABO", version = 1, value = "B Positive").andExpect { status { isOk() } }
            results.validate(lab.bench, abo, version = 2).andExpect { status { isOk() } }

            // A validated test is past the bench: it is sent back first, and nothing is set aside until then.
            reject(lab.bench, tube.specimenId).andExpect {
                status { isUnprocessableContent() }
                jsonPath("$.code") { value("ORDERS_TESTS_PAST_BENCH") }
            }
            JsonPath.read<String>(details(lab.bench, cbc), "$.status") shouldBe "in-process"
            labs.itemStatuses(desk, visit) shouldBe listOf("in_process", "technically_validated")
            sendBack(lab.bench, awaitReport(lab.bench), abo)

            reject(lab.bench, tube.specimenId).andExpect {
                status { isOk() }
                jsonPath("$.status") { value("rejected") }
                jsonPath("$.rejection.recollection.status") { value("open") }
            }
            // The tests wait for another sample, and what was recorded on this one is kept, out of the way.
            labs.itemStatuses(desk, visit) shouldBe listOf("ordered", "ordered")
            val aside = details(lab.bench, cbc)
            JsonPath.read<String>(aside, "$.status") shouldBe "sample-rejected"
            JsonPath.read<String>(aside, "$.results[0].value.reportedValue") shouldBe "13.1"
            JsonPath.read<String>(details(lab.bench, abo), "$.status") shouldBe "sample-rejected"
            worklist(lab.bench).let {
                it shouldNotContain cbc.toString()
                it shouldNotContain abo.toString()
            }
            val version = JsonPath.read<Int>(aside, "$.version")
            results.enter(lab.bench, cbc, "TLC", version = version, value = "7.50").andExpect {
                status { isUnprocessableContent() }
                jsonPath("$.code") { value("RESULTS_SAMPLE_REJECTED") }
            }
            results.validate(lab.bench, cbc, version = version).andExpect { jsonPath("$.code") { value("RESULTS_SAMPLE_REJECTED") } }

            // The recollected sample, once accepted, has its own test results, with no values.
            val again =
                mvc
                    .put("$SPECIMENS/${tube.specimenId}/recollection") { send(desk) }
                    .andExpect { status { isOk() } }
                    .andReturn()
                    .response.contentAsString
            val recollected = UUID.fromString(JsonPath.read(again, "$.id"))
            step(labs.staff(lab.tenant, StandardRole.PHLEBOTOMIST), recollected, "collection")
            step(lab.bench, recollected, "receipt")
            step(lab.bench, recollected, "acceptance")
            val fresh = results.await(lab.bench, JsonPath.read(again, "$.sampleId"), count = 2)
            fresh.getValue("CBC") shouldNotBe cbc
            details(lab.bench, fresh.getValue("CBC")).let {
                JsonPath.read<String>(it, "$.status") shouldBe "in-process"
                JsonPath.read<Int>(it, "$.values") shouldBe 0
            }
            labs.itemStatuses(desk, visit) shouldBe listOf("in_process", "in_process")
            labs.audited(lab.tenant, "results").filter { it == "results.test-result.sample-rejected" } shouldHaveSize 2
            labs.audited(lab.tenant, "specimen") shouldContain "specimen.sample.rejected"
        }

        @Test
        @Verifies("REQ-SPEC-022")
        fun `a sample accepted with remarks shows them on its tests and its aliquots', which are never validated in a batch`() {
            val lab = results.lab()
            val tube = instruments.receivedSample(lab.tenant, lab.cbc, lab.abo)
            acceptWith(lab.bench, tube.specimenId, "unknown").andExpect { status { isBadRequest() } }
            acceptWith(lab.bench, tube.specimenId, "low-volume", "haemolysed").andExpect {
                status { isOk() }
                jsonPath("$.status") { value("accepted") }
                jsonPath("$.remarks") { value(contains("haemolysed", "low-volume")) }
            }
            // Remarks belong to the acceptance: accepting again changes nothing.
            acceptWith(lab.bench, tube.specimenId, "icteric").andExpect {
                jsonPath("$.remarks") { value(contains("haemolysed", "low-volume")) }
            }

            val tests = results.await(lab.bench, tube.sampleId, count = 2)
            val abo = details(lab.bench, tests.getValue("ABO"))
            JsonPath.read<List<String>>(abo, "$.sampleRemarks") shouldBe listOf("haemolysed", "low-volume")
            JsonPath.read<Boolean>(abo, "$.reviewNeeded") shouldBe true

            val sample = mvc.get("$SPECIMENS/${tube.specimenId}") { with(lab.bench) }.andReturn().response.contentAsString
            val item = JsonPath.read<String>(sample, "$.tests[0].orderItemId")
            mvc
                .post("$SPECIMENS/${tube.specimenId}/aliquots") {
                    send(lab.bench, mapOf("orderItemIds" to listOf(item)))
                    header("Idempotency-Key", UUID.randomUUID())
                }.andExpect {
                    status { isCreated() }
                    jsonPath("$.aliquot.remarks") { value(contains("haemolysed", "low-volume")) }
                }
        }

        private fun acceptWith(
            staff: RequestPostProcessor,
            specimen: UUID,
            vararg remarks: String,
        ): ResultActionsDsl = mvc.put("$SPECIMENS/$specimen/acceptance") { send(staff, mapOf("remarks" to remarks)) }

        private fun reject(
            staff: RequestPostProcessor,
            specimen: UUID,
        ): ResultActionsDsl = mvc.put("$SPECIMENS/$specimen/rejection") { send(staff, mapOf("reason" to "haemolysed")) }

        private fun step(
            staff: RequestPostProcessor,
            specimen: UUID,
            step: String,
        ) {
            mvc.put("$SPECIMENS/$specimen/$step") { send(staff) }.andExpect { status { isOk() } }
        }

        /** The visit's report, once reporting has heard of its first validated test. */
        private fun awaitReport(staff: RequestPostProcessor): UUID {
            var body = ""
            await().atMost(WAIT).until {
                body = mvc.get("$REPORTS?status=draft") { with(staff) }.andReturn().response.contentAsString
                JsonPath.read<List<String>>(body, "$.items[*].id").isNotEmpty()
            }
            return UUID.fromString(JsonPath.read(body, "$.items[0].id"))
        }

        private fun sendBack(
            staff: RequestPostProcessor,
            report: UUID,
            test: UUID,
        ) {
            mvc
                .post("$REPORTS/$report/test-returns") {
                    send(staff, mapOf("reason" to "The sample is haemolysed", "testResultIds" to listOf(test)))
                    header("Idempotency-Key", UUID.randomUUID())
                }.andExpect { status { isOk() } }
        }

        private fun details(
            staff: RequestPostProcessor,
            test: UUID,
        ): String =
            mvc
                .get("$TEST_RESULTS/$test") { with(staff) }
                .andExpect { status { isOk() } }
                .andReturn()
                .response.contentAsString

        /** The IDs of the test results on [staff]'s worklist. */
        private fun worklist(staff: RequestPostProcessor): List<String> =
            JsonPath.read(mvc.get(TEST_RESULTS) { with(staff) }.andReturn().response.contentAsString, "$.items[*].id")

        private fun org.springframework.test.web.servlet.MockHttpServletRequestDsl.send(
            staff: RequestPostProcessor,
            body: Any? = null,
        ) {
            with(staff)
            with(csrfToken())
            body?.let {
                contentType = MediaType.APPLICATION_JSON
                content = json.writeValueAsString(it)
            }
        }

        private companion object {
            const val SPECIMENS = "/api/v1/specimen/specimens"
            const val REPORTS = "/api/v1/reporting/reports"
            val WAIT: Duration = Duration.ofSeconds(10)
        }
    }

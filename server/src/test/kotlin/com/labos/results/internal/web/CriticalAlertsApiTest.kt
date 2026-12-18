package com.labos.results.internal.web

import com.jayway.jsonpath.JsonPath
import com.labos.platform.StandardRole
import com.labos.test.IntegrationTest
import com.labos.test.TestCatalog
import com.labos.test.TestInstruments
import com.labos.test.TestLabs
import com.labos.test.TestResults
import com.labos.test.TestTenant
import com.labos.test.csrfToken
import com.labos.testkit.Verifies
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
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
import java.time.OffsetDateTime
import java.util.UUID

/**
 * Critical values, the alerts they open and the calls about them (ADR-068). Placeholder critical
 * limits, invented patients, made-up names and numbers.
 */
@IntegrationTest
internal class CriticalAlertsApiTest
    @Autowired
    constructor(
        private val mvc: MockMvc,
        private val labs: TestLabs,
        private val instruments: TestInstruments,
        private val results: TestResults,
        private val json: JsonMapper,
    ) {
        @Test
        @Verifies("REQ-CATL-009", "REQ-RSLT-009")
        fun `a critical value is flagged and opens one alert, due within the lab's call time, which a later critical value joins`() {
            val lab = criticalLab()
            mvc
                .put(POLICY) {
                    with(lab.bench)
                    with(csrfToken())
                    contentType = MediaType.APPLICATION_JSON
                    content = """{"callWithinMinutes": 15}"""
                }.andExpect { status { isForbidden() } }
            setCallTime(lab, 15).andExpect { jsonPath("$.callWithinMinutes") { value(15) } }
            val id = lab.testResult()

            results.enter(lab.bench, id, "HB", version = 1, value = "6.5").andExpect {
                status { isOk() }
                jsonPath("$.results[0].value.flag") { value("critical-low") }
                jsonPath("$.results[0].value.range.criticalLow") { value("7.0") }
                jsonPath("$.results[0].value.range.criticalHigh") { value("20.0") }
            }
            results.enter(lab.bench, id, "HB", version = 2, value = "6.1", reason = "Rerun to confirm").andExpect { status { isOk() } }

            val board = openBoard(lab.bench)
            JsonPath.read<List<String>>(board, "$.items[*].test.id") shouldContainExactly listOf(id.toString())
            JsonPath.read<String>(board, "$.items[0].status") shouldBe "open"
            JsonPath.read<String>(board, "$.items[0].criticalValues[0].reportedValue") shouldBe "6.1"
            JsonPath.read<String>(board, "$.items[0].criticalValues[0].flag") shouldBe "critical-low"
            val opened = OffsetDateTime.parse(JsonPath.read(board, "$.items[0].openedAt"))
            val due = OffsetDateTime.parse(JsonPath.read(board, "$.items[0].dueAt"))
            Duration.between(opened, due) shouldBe Duration.ofMinutes(15)
            labs.audited(lab.tenant, "results").filter { it.startsWith("results.critical") } shouldContainExactly
                listOf("results.critical-policy.changed", "results.critical-alert.opened")
        }

        @Test
        @Verifies("REQ-RSLT-010")
        fun `each call is logged, one that reaches someone closes the alert with its read-back, and a closed alert takes no more calls`() {
            val lab = criticalLab()
            val id = lab.testResult()
            results.enter(lab.bench, id, "HB", version = 1, value = "21.4").andExpect { status { isOk() } }
            val alert = JsonPath.read<String>(openBoard(lab.bench), "$.items[0].id")

            call(lab.bench, alert, mapOf("person" to " ", "relation" to "doctor", "phone" to "call me", "reached" to true)).andExpect {
                status { isBadRequest() }
                jsonPath("$.code") { value("RESULTS_CRITICAL_CALL_INVALID") }
                jsonPath("$.errors[*].field") { value(org.hamcrest.Matchers.contains("person", "phone", "readBack")) }
            }
            call(
                lab.bench,
                alert,
                mapOf("person" to "Dr Invented", "relation" to "doctor", "phone" to "+91 99999 00001", "reached" to false),
            )
                .andExpect {
                    status { isCreated() }
                    jsonPath("$.status") { value("open") }
                    jsonPath("$.calls[0].reached") { value(false) }
                }
            val reached =
                mapOf(
                    "person" to "Dr Invented",
                    "relation" to "doctor",
                    "phone" to "+91 99999 00001",
                    "reached" to true,
                    "readBack" to "Haemoglobin 21.4, high, repeat sample advised",
                )
            val key = UUID.randomUUID()
            repeat(2) {
                call(lab.bench, alert, reached, key).andExpect {
                    status { isCreated() }
                    jsonPath("$.status") { value("called") }
                    jsonPath("$.calls.length()") { value(2) }
                    jsonPath("$.calls[1].readBack") { value("Haemoglobin 21.4, high, repeat sample advised") }
                }
            }
            call(lab.bench, alert, reached).andExpect {
                status { isUnprocessableContent() }
                jsonPath("$.code") { value("RESULTS_ALERT_CLOSED") }
            }

            JsonPath.read<List<Any>>(openBoard(lab.bench), "$.items") shouldBe emptyList()
            val closed = mvc.get("$ALERTS?status=closed") { with(lab.bench) }.andReturn().response.contentAsString
            JsonPath.read<String>(closed, "$.items[0].status") shouldBe "called"
            labs.audited(lab.tenant, "results.critical-call") shouldContainExactly
                listOf("results.critical-call.logged", "results.critical-call.logged")
        }

        @Test
        @Verifies("REQ-RSLT-009")
        fun `an alert closes as replaced when its value is replaced by one that isn't critical, and staff of other sites don't see it`() {
            val lab = criticalLab()
            val id = lab.testResult()
            results.enter(lab.bench, id, "HB", version = 1, value = "6.0").andExpect { status { isOk() } }
            val elsewhere = labs.staff(lab.tenant, StandardRole.TECHNOLOGIST, labs.addSite(lab.tenant, "EAST"))
            JsonPath.read<List<Any>>(openBoard(elsewhere), "$.items") shouldBe emptyList()
            val alert = JsonPath.read<String>(openBoard(lab.bench), "$.items[0].id")
            call(elsewhere, alert, mapOf("person" to "Dr Invented", "relation" to "doctor", "phone" to "9999900001", "reached" to false))
                .andExpect { status { isNotFound() } }

            results.enter(lab.bench, id, "HB", version = 2, value = "12.6", reason = "Wrong sample run").andExpect { status { isOk() } }

            JsonPath.read<List<Any>>(openBoard(lab.bench), "$.items") shouldBe emptyList()
            val closed = mvc.get("$ALERTS?status=closed") { with(lab.bench) }.andReturn().response.contentAsString
            JsonPath.read<String>(closed, "$.items[0].status") shouldBe "replaced"
            JsonPath.read<List<Any>>(closed, "$.items[0].criticalValues") shouldBe emptyList()
        }

        private fun criticalLab(): CriticalLab {
            val lab = results.lab()
            val test = labs.pricedTest(lab.tenant, "CRIT", CRIT_PAISE, parameters = TestCatalog.CRITICAL_HAEMOGLOBIN)
            return CriticalLab(lab.tenant, test, lab.bench)
        }

        private fun CriticalLab.testResult(): UUID {
            val tube = instruments.acceptedSample(tenant, test)
            return results.await(bench, tube.sampleId, count = 1).getValue("CRIT")
        }

        private fun setCallTime(
            lab: CriticalLab,
            minutes: Int,
        ): ResultActionsDsl =
            mvc.put(POLICY) {
                with(labs.staff(lab.tenant, StandardRole.LAB_ADMIN))
                with(csrfToken())
                contentType = MediaType.APPLICATION_JSON
                content = """{"callWithinMinutes": $minutes}"""
            }

        private fun openBoard(staff: RequestPostProcessor): String = mvc.get(ALERTS) { with(staff) }.andReturn().response.contentAsString

        private fun call(
            staff: RequestPostProcessor,
            alert: String,
            body: Map<String, Any>,
            key: UUID = UUID.randomUUID(),
        ): ResultActionsDsl =
            mvc.post("$ALERTS/$alert/calls") {
                with(staff)
                with(csrfToken())
                header("Idempotency-Key", key.toString())
                contentType = MediaType.APPLICATION_JSON
                content = json.writeValueAsString(body)
            }

        private data class CriticalLab(
            val tenant: TestTenant,
            val test: UUID,
            val bench: RequestPostProcessor,
        )

        private companion object {
            const val ALERTS = "/api/v1/results/critical-alerts"
            const val POLICY = "/api/v1/results/critical-policy"
            const val CRIT_PAISE = 25_000L
        }
    }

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
import io.kotest.matchers.shouldNotBe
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
        @Verifies("REQ-RSLT-004", "REQ-RSLT-009")
        fun `a patient no one range applies to is recorded against the critical limits alone, and a value beyond them opens an alert`() {
            val lab = results.lab()
            val parameters = listOf(TestCatalog.parameter("HB", "HB", 1, TestCatalog.range("female", 12, 15.5, criticalLow = 7)))
            val test = labs.pricedTest(lab.tenant, "HBF", CRIT_PAISE, parameters = parameters)
            val patient = labs.patient(labs.staff(lab.tenant, StandardRole.FRONT_DESK), sex = "other")
            val tube = instruments.acceptedSample(lab.tenant, test, patient = patient)
            val id = results.await(lab.bench, tube.sampleId, count = 1).getValue("HBF")

            results.enter(lab.bench, id, "HB", version = 1, value = "13.0").andExpect {
                status { isOk() }
                jsonPath("$.results[0].value.flag") { value("no-range") }
                jsonPath("$.results[0].value.range.criticalLow") { value("7.0") }
                jsonPath("$.results[0].value.range.low") { doesNotExist() }
            }
            results.enter(lab.bench, id, "HB", version = 2, value = "6.0", reason = "Rerun after mixing").andExpect {
                status { isOk() }
                jsonPath("$.results[0].value.flag") { value("critical-low") }
            }
            JsonPath.read<List<String>>(openBoard(lab.bench), "$.items[*].test.id") shouldContainExactly listOf(id.toString())
        }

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
        @Verifies("REQ-RSLT-009")
        fun `an alert stays open while its value is critical, though a value calculated from it isn't, and closes once no value is`() {
            val lab = results.lab()
            val parameters =
                listOf(
                    TestCatalog.parameter("A", "HB", 1, TestCatalog.range("any", 12, 15.5, criticalHigh = 20)),
                    TestCatalog.parameter("B", "TLC", 2, TestCatalog.range("any", 4, 11)),
                    TestCatalog.parameter("R", "HB", 1, TestCatalog.range("any", 20, 40)) +
                        mapOf("calculation" to mapOf("formula" to "{A} / {B} * 10", "source" to "Placeholder")),
                )
            val test = labs.pricedTest(lab.tenant, "CALC", CRIT_PAISE, parameters = parameters)
            val tube = instruments.acceptedSample(lab.tenant, test)
            val id = results.await(lab.bench, tube.sampleId, count = 1).getValue("CALC")
            results.enter(lab.bench, id, "B", version = 1, value = "8.00").andExpect { status { isOk() } }

            results.enter(lab.bench, id, "A", version = 2, value = "25.0").andExpect {
                status { isOk() }
                jsonPath("$.results[0].value.flag") { value("critical-high") }
                jsonPath("$.results[2].value.flag") { value("normal") }
            }
            JsonPath.read<List<String>>(openBoard(lab.bench), "$.items[*].test.id") shouldContainExactly listOf(id.toString())

            results.enter(lab.bench, id, "A", version = 3, value = "14.0", reason = "Rerun after mixing").andExpect { status { isOk() } }
            JsonPath.read<List<String>>(openBoard(lab.bench), "$.items[*].test.id") shouldContainExactly emptyList()
            labs.audited(lab.tenant, "results").filter { it.startsWith("results.critical-alert") } shouldContainExactly
                listOf("results.critical-alert.opened", "results.critical-alert.replaced")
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

        @Test
        @Verifies("REQ-RSLT-022")
        fun `a value behind a limit sign opens an alert when the sign puts it beyond a critical limit, and none when it settles nothing`() {
            val lab = criticalLab()
            val id = lab.testResult()

            results.enter(lab.bench, id, "HB", version = 1, value = ">5").andExpect {
                status { isOk() }
                jsonPath("$.results[0].value.flag") { value("not-numeric") }
            }
            JsonPath.read<List<Any>>(openBoard(lab.bench), "$.items") shouldBe emptyList()

            results.enter(lab.bench, id, "HB", version = 2, value = ">20", reason = "Read again").andExpect {
                status { isOk() }
                jsonPath("$.results[0].value.reportedValue") { value(">20") }
                jsonPath("$.results[0].value.flag") { value("critical-high") }
            }
            val board = openBoard(lab.bench)
            JsonPath.read<List<String>>(board, "$.items[*].test.id") shouldContainExactly listOf(id.toString())
            JsonPath.read<String>(board, "$.items[0].criticalValues[0].reportedValue") shouldBe ">20"
        }

        @Test
        @Verifies("REQ-RSLT-023")
        fun `a critical value someone was told of, then corrected, opens an alert for a call back, which only a call closes`() {
            val lab = criticalLab()
            val id = lab.testResult()
            val reached = mapOf("person" to "Dr Invented", "relation" to "doctor", "phone" to "9999900001", "reached" to true)
            results.enter(lab.bench, id, "HB", version = 1, value = "6.0").andExpect { status { isOk() } }
            val called = JsonPath.read<String>(openBoard(lab.bench), "$.items[0].id")
            call(lab.bench, called, reached + ("readBack" to "Haemoglobin 6.0, critical low")).andExpect { status { isCreated() } }

            results.enter(lab.bench, id, "HB", version = 2, value = "12.6", reason = "Wrong sample run").andExpect { status { isOk() } }

            val board = openBoard(lab.bench)
            val callBack = JsonPath.read<String>(board, "$.items[0].id")
            callBack shouldNotBe called
            JsonPath.read<String>(board, "$.items[0].callBack.alertId") shouldBe called
            JsonPath.read<List<String>>(board, "$.items[0].callBack.calls[*].person") shouldContainExactly listOf("Dr Invented")
            JsonPath.read<List<Any>>(board, "$.items[0].criticalValues") shouldBe emptyList()
            // Another value that isn't critical doesn't close it as replaced, and opens no second call back.
            results.enter(lab.bench, id, "HB", version = 3, value = "12.8", reason = "Read again").andExpect { status { isOk() } }
            JsonPath.read<List<String>>(openBoard(lab.bench), "$.items[*].id") shouldContainExactly listOf(callBack)

            call(lab.bench, callBack, reached + ("readBack" to "Haemoglobin 12.8, corrected")).andExpect {
                status { isCreated() }
                jsonPath("$.status") { value("called") }
            }
            results.enter(lab.bench, id, "HB", version = 4, value = "12.9", reason = "Read again").andExpect { status { isOk() } }
            JsonPath.read<List<Any>>(openBoard(lab.bench), "$.items") shouldBe emptyList()
            labs.audited(lab.tenant, "results").filter { it.startsWith("results.critical-alert") } shouldContainExactly
                listOf("results.critical-alert.opened", "results.critical-alert.call-back-opened")
        }

        @Test
        @Verifies("REQ-RSLT-009", "REQ-REPT-021")
        fun `the board lists a sensitive test's alert without its values, which are seen by opening the test`() {
            val lab = criticalLab(sensitive = true)
            val id = lab.testResult()
            results.enter(lab.bench, id, "HB", version = 1, value = "6.5").andExpect {
                jsonPath("$.results[0].value.flag") { value("critical-low") }
            }

            val board = openBoard(labs.staff(lab.tenant, StandardRole.LAB_ADMIN))
            JsonPath.read<List<String>>(board, "$.items[*].test.id") shouldContainExactly listOf(id.toString())
            JsonPath.read<Boolean>(board, "$.items[0].test.sensitive") shouldBe true
            JsonPath.read<List<Any>>(board, "$.items[0].criticalValues") shouldBe emptyList()
            JsonPath.read<List<Any>>(openBoard(lab.bench), "$.items[0].criticalValues") shouldBe emptyList()
        }

        @Test
        @Verifies("REQ-RSLT-033", "REQ-RSLT-009")
        fun `a critical value withdrawn as another sample's closes its alert, or owes whoever was told of it a call back`() {
            val lab = criticalLab()
            val untold = lab.testResult()
            results.enter(lab.bench, untold, "HB", version = 1, value = "6.5").andExpect { status { isOk() } }
            results.withdraw(lab.bench, untold, version = 2, reason = "Tubes swapped").andExpect { status { isOk() } }
            JsonPath.read<List<Any>>(openBoard(lab.bench), "$.items").size shouldBe 0

            val told = lab.testResult()
            results.enter(lab.bench, told, "HB", version = 1, value = "6.5").andExpect { status { isOk() } }
            val alert = JsonPath.read<String>(openBoard(lab.bench), "$.items[0].id")
            val reached =
                mapOf(
                    "person" to "Dr Invented",
                    "relation" to "doctor",
                    "phone" to "9999900001",
                    "reached" to true,
                    "readBack" to "Haemoglobin 6.5, critical low",
                )
            call(lab.bench, alert, reached).andExpect { status { isCreated() } }
            results.withdraw(lab.bench, told, version = 2, reason = "Tubes swapped").andExpect { status { isOk() } }
            val board = openBoard(lab.bench)
            JsonPath.read<List<String>>(board, "$.items[*].test.id") shouldContainExactly listOf(told.toString())
            JsonPath.read<String>(board, "$.items[0].id") shouldNotBe alert
        }

        private fun criticalLab(sensitive: Boolean = false): CriticalLab {
            val lab = results.lab()
            val test =
                labs.pricedTest(lab.tenant, "CRIT", CRIT_PAISE, parameters = TestCatalog.CRITICAL_HAEMOGLOBIN, sensitive = sensitive)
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

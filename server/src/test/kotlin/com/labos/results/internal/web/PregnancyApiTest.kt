package com.labos.results.internal.web

import com.jayway.jsonpath.JsonPath
import com.labos.platform.StandardRole
import com.labos.test.IntegrationTest
import com.labos.test.TestCatalog
import com.labos.test.TestInstruments
import com.labos.test.TestLabs
import com.labos.test.TestResults
import com.labos.test.csrfToken
import com.labos.testkit.Verifies
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.request.RequestPostProcessor
import tools.jackson.databind.json.JsonMapper
import java.util.UUID

/** Ranges by trimester, from the desk's answer to the value (ADR-110). Invented patients, placeholder ranges. */
@IntegrationTest
internal class PregnancyApiTest
    @Autowired
    constructor(
        private val mvc: MockMvc,
        private val labs: TestLabs,
        private val instruments: TestInstruments,
        private val results: TestResults,
        private val json: JsonMapper,
    ) {
        @Test
        @Verifies("REQ-CATL-012", "REQ-ORDR-018", "REQ-RSLT-026")
        fun `weeks the desk didn't ask for are corrected on the visit, and its values are read again by trimester`() {
            val lab = results.lab()
            val test = labs.pricedTest(lab.tenant, "ANC", PRICE_PAISE, parameters = TestCatalog.HAEMOGLOBIN_BY_TRIMESTER)
            val tube = instruments.acceptedSample(lab.tenant, test)
            val id = results.await(lab.bench, tube.sampleId, count = 1).getValue("ANC")
            val entered = results.enter(lab.bench, id, "HB", version = 1, value = "10.5").andExpect { status { isOk() } }.body()
            JsonPath.read<String>(entered, "$.results[0].value.flag") shouldBe "low"
            JsonPath.read<Map<String, Any>>(entered, "$").containsKey("patientPregnancy") shouldBe false
            val visit = UUID.fromString(JsonPath.read(entered, "$.visitId"))
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)

            // Pregnant, for weeks nobody knows: never read against the ordinary range.
            correct(desk, visit, pregnant = true, weeks = null).andExpect {
                status { isCreated() }
                jsonPath("$.patient.pregnant") { value(true) }
                jsonPath("$.patient.gestationWeeks") { doesNotExist() }
            }
            val unknown = awaitPregnancy(lab.bench, id, "unknown")
            JsonPath.read<String>(unknown, "$.results[0].value.flag") shouldBe "no-range"

            correct(desk, visit, pregnant = true, weeks = 20).andExpect {
                status { isCreated() }
                jsonPath("$.patient.gestationWeeks") { value(20) }
                jsonPath("$.pregnancyCorrections.length()") { value(2) }
                jsonPath("$.pregnancyCorrections[1].previous.pregnant") { value(true) }
                jsonPath("$.pregnancyCorrections[1].corrected.gestationWeeks") { value(20) }
                jsonPath("$.pregnancyCorrections[1].reason") { value(REASON) }
                jsonPath("$.pregnancyCorrections[1].correctedBy") { exists() }
            }
            val second = awaitPregnancy(lab.bench, id, "second")
            JsonPath.read<String>(second, "$.results[0].value.flag") shouldBe "normal"
            JsonPath.read<String>(second, "$.results[0].value.reportedValue") shouldBe "10.5"
            JsonPath.read<List<Any>>(second, "$.results[0].revisions") shouldHaveSize 3

            // Once validated, it says so instead of changing.
            results.validate(lab.bench, id, JsonPath.read(second, "$.version")).andExpect { status { isOk() } }
            correct(desk, visit, pregnant = true, weeks = 10).andExpect { status { isCreated() } }
            val validated =
                results.awaitDetails(lab.bench, id) { JsonPath.read<Map<String, Any>>(it, "$").containsKey("patientCorrected") }
            JsonPath.read<String>(validated, "$.patientPregnancy") shouldBe "second"
            JsonPath.read<List<Any>>(validated, "$.results[0].revisions") shouldHaveSize 3
        }

        @Test
        @Verifies("REQ-ORDR-018")
        fun `a correction names each field it can't take, and only staff who correct visits make one`() {
            val lab = results.lab()
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val visit = labs.visit(desk, labs.patient(desk), lab.tenant.siteId, lab.cbc)

            fun errors(
                pregnant: Boolean?,
                weeks: Int?,
                reason: String = REASON,
            ): List<Pair<String, String>> {
                val body = correct(desk, visit, pregnant, weeks, reason).andExpect { status { isBadRequest() } }.body()
                return JsonPath
                    .read<List<String>>(body, "$.errors[*].field")
                    .zip(JsonPath.read<List<String>>(body, "$.errors[*].code"))
            }

            errors(pregnant = false, weeks = 12) shouldContainExactly listOf("gestationWeeks" to "NotAllowed")
            errors(pregnant = null, weeks = 12) shouldContainExactly listOf("gestationWeeks" to "NotAllowed")
            errors(pregnant = null, weeks = null) shouldContainExactly listOf("pregnant" to "Unchanged")
            errors(pregnant = true, weeks = 12, reason = " ") shouldContainExactly listOf("reason" to "Required")
            correct(lab.bench, visit, pregnant = true, weeks = 12).andExpect { status { isForbidden() } }
            val elsewhere = labs.staff(labs.tenants.create(), StandardRole.FRONT_DESK)
            correct(elsewhere, visit, pregnant = true, weeks = 12).andExpect { status { isNotFound() } }
            mvc.get("$VISITS/$visit") { with(desk) }.andExpect { jsonPath("$.patient.pregnant") { doesNotExist() } }
        }

        private fun awaitPregnancy(
            bench: RequestPostProcessor,
            id: UUID,
            stage: String,
        ): String = results.awaitDetails(bench, id) { JsonPath.read<Map<String, Any>>(it, "$")["patientPregnancy"] == stage }

        private fun correct(
            staff: RequestPostProcessor,
            visit: UUID,
            pregnant: Boolean?,
            weeks: Int?,
            reason: String = REASON,
        ): ResultActionsDsl =
            mvc.post("$VISITS/$visit/pregnancy-corrections") {
                with(staff)
                with(csrfToken())
                header("Idempotency-Key", UUID.randomUUID())
                contentType = MediaType.APPLICATION_JSON
                content =
                    json.writeValueAsString(
                        mapOf("pregnant" to pregnant, "gestationWeeks" to weeks, "reason" to reason).filterValues { it != null },
                    )
            }

        private fun ResultActionsDsl.body(): String = andReturn().response.contentAsString

        private companion object {
            const val VISITS = "/api/v1/orders/visits"
            const val PRICE_PAISE = 30_000L
            const val REASON = "The desk didn't ask for the weeks"
        }
    }

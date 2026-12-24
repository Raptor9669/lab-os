package com.labos.results.internal.web

import com.jayway.jsonpath.JsonPath
import com.labos.platform.StandardRole
import com.labos.test.IntegrationTest
import com.labos.test.TestCatalog
import com.labos.test.TestInstruments
import com.labos.test.TestLabs
import com.labos.test.TestResults
import com.labos.testkit.Verifies
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.web.servlet.request.RequestPostProcessor
import java.util.UUID

/** Reading earlier results against a corrected reference range (ADR-145). Invented samples and values, placeholder ranges. */
@IntegrationTest
internal class RangeCorrectionApiTest
    @Autowired
    constructor(
        private val labs: TestLabs,
        private val catalog: TestCatalog,
        private val instruments: TestInstruments,
        private val results: TestResults,
    ) {
        @Test
        @Verifies("REQ-RSLT-034", "REQ-RSLT-035")
        fun `a signatory sees the results a corrected range changes, and has the chosen ones read again`() {
            val lab = results.lab()
            val signatory = labs.staff(lab.tenant, StandardRole.SIGNATORY)
            val test = labs.pricedTest(lab.tenant, CODE, PAISE, parameters = TestCatalog.WRONG_RANGE)
            val result = { results.await(lab.bench, instruments.acceptedSample(lab.tenant, test).sampleId, count = 1).getValue(CODE) }
            val toValidate = result()
            val unread = result()
            val validated = result()
            val unchanged = result()
            listOf(toValidate, validated).forEach {
                results.enter(lab.bench, it, "HB", version = 1, value = "11.5").andExpect { status { isOk() } }
            }
            results.enter(lab.bench, unchanged, "HB", version = 1, value = "13.0").andExpect { status { isOk() } }
            results.validate(lab.bench, validated, version = 2).andExpect { status { isOk() } }
            results.affected(signatory, test).andExpect { jsonPath("$.items.length()") { value(0) } }

            catalog.approveNewVersion(lab.tenant, test, testVersion = 2, name = "Corrected", parameters = TestCatalog.CORRECTED_RANGE)

            results.affected(lab.bench, test).andExpect { status { isForbidden() } }
            val shown = results.affected(signatory, test).andExpect { status { isOk() } }.andReturn().response.contentAsString
            // The one still in range prints the corrected range too, so it is among them.
            JsonPath.read<List<String>>(shown, "$.items[*].test.id") shouldContainExactlyInAnyOrder
                listOf(toValidate, unread, validated, unchanged).map { it.toString() }
            val change = "$.items[?(@.test.id == '$toValidate')].changes[0]"
            JsonPath.read<List<String>>(shown, "$change.value") shouldContainExactly listOf("11.5")
            JsonPath.read<List<String>>(shown, "$change.flagBefore") shouldContainExactly listOf("normal")
            JsonPath.read<List<String>>(shown, "$change.flagAfter") shouldContainExactly listOf("low")
            val version = UUID.fromString(JsonPath.read(shown, "$.versionId"))
            val chosen = listOf(toValidate, unread, validated)

            results.correctRanges(lab.bench, test, version, chosen, REASON).andExpect { status { isForbidden() } }
            results.correctRanges(signatory, test, version, chosen, "  ").andExpect {
                status { isBadRequest() }
                jsonPath("$.code") { value("RESULTS_RANGE_CORRECTION_INVALID") }
                jsonPath("$.errors[0].field") { value("reason") }
            }
            results.correctRanges(signatory, test, UUID.randomUUID(), chosen, REASON).andExpect {
                status { isConflict() }
                jsonPath("$.code") { value("RESULTS_RANGES_CHANGED_AGAIN") }
            }
            val elsewhere = labs.staff(labs.tenants.create(), StandardRole.SIGNATORY)
            results.correctRanges(elsewhere, test, version, chosen, REASON).andExpect { status { isUnprocessableContent() } }
            results.correctRanges(signatory, test, version, chosen, REASON).andExpect {
                status { isCreated() }
                jsonPath("$.reread") { value(2) }
                jsonPath("$.toSendBack") { value(1) }
            }

            val reread = results.awaitDetails(lab.bench, toValidate) { true }
            JsonPath.read<String>(reread, "$.results[0].value.flag") shouldBe "low"
            JsonPath.read<String>(reread, "$.results[0].value.reason") shouldBe "The test's reference range was corrected"
            // A value entered from now on is read against the corrected range.
            results.enter(lab.bench, unread, "HB", version = versionOf(lab.bench, unread), value = "11.5").andExpect {
                status { isOk() }
                jsonPath("$.results[0].value.flag") { value("low") }
            }
            // A validated value never changes by itself.
            val kept = results.awaitDetails(lab.bench, validated) { true }
            JsonPath.read<Boolean>(kept, "$.rangesCorrected") shouldBe true
            JsonPath.read<String>(kept, "$.results[0].value.flag") shouldBe "normal"
            results.affected(signatory, test).andExpect {
                jsonPath("$.items[*].test.id") { value(org.hamcrest.Matchers.contains(unchanged.toString())) }
            }
            labs.audited(lab.tenant, "results.test-result").count { it == "results.test-result.ranges-corrected" } shouldBe chosen.size
        }

        @Test
        @Verifies("REQ-RSLT-034")
        fun `a version that measures in another way changes no earlier result`() {
            val lab = results.lab()
            val signatory = labs.staff(lab.tenant, StandardRole.SIGNATORY)
            val test = labs.pricedTest(lab.tenant, CODE, PAISE, parameters = TestCatalog.WRONG_RANGE)
            val id = results.await(lab.bench, instruments.acceptedSample(lab.tenant, test).sampleId, count = 1).getValue(CODE)
            val decimals = TestCatalog.CORRECTED_RANGE.map { it + ("decimals" to 2) }
            catalog.approveNewVersion(lab.tenant, test, testVersion = 2, name = "Two decimals", parameters = decimals)

            val shown = results.affected(signatory, test).andReturn().response.contentAsString
            JsonPath.read<List<Any>>(shown, "$.items").size shouldBe 0
            val version = UUID.fromString(JsonPath.read(shown, "$.versionId"))
            results.correctRanges(signatory, test, version, listOf(id), REASON).andExpect {
                status { isBadRequest() }
                jsonPath("$.errors[0].code") { value("NotCorrectable") }
            }
        }

        private fun versionOf(
            staff: RequestPostProcessor,
            id: UUID,
        ): Int = JsonPath.read(results.awaitDetails(staff, id) { true }, "$.version")

        private companion object {
            const val CODE = "RNG"
            const val PAISE = 20_000L
            const val REASON = "The low limit was typed as 11 in place of 12"
        }
    }

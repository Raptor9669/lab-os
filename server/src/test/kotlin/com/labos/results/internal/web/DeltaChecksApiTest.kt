package com.labos.results.internal.web

import com.jayway.jsonpath.JsonPath
import com.labos.platform.StandardRole
import com.labos.test.IntegrationTest
import com.labos.test.TestCatalog
import com.labos.test.TestInstruments
import com.labos.test.TestLabs
import com.labos.test.TestResults
import com.labos.testkit.Verifies
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import java.util.UUID

/** Delta checks against a patient's last validated value (ADR-070). A placeholder rule, invented patients. */
@IntegrationTest
internal class DeltaChecksApiTest
    @Autowired
    constructor(
        private val mvc: MockMvc,
        private val labs: TestLabs,
        private val instruments: TestInstruments,
        private val results: TestResults,
    ) {
        @Test
        @Verifies("REQ-CATL-010", "REQ-RSLT-012")
        fun `a value too far from the patient's last validated one fails its delta check and needs review`() {
            val lab = results.lab()
            val test = labs.pricedTest(lab.tenant, "DLT", DLT_PAISE, parameters = TestCatalog.DELTA_HAEMOGLOBIN)
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val patient = labs.patient(desk)

            fun testResult(of: UUID): UUID {
                val tube = instruments.acceptedSample(lab.tenant, test, patient = of)
                return results.await(lab.bench, tube.sampleId, count = 1).getValue("DLT")
            }

            // The first value has nothing to compare, and a value not yet validated is not compared with.
            val first = testResult(patient)
            results.enter(lab.bench, first, "HB", version = 1, value = "13.0").andExpect {
                status { isOk() }
                jsonPath("$.results[0].value.delta") { doesNotExist() }
            }
            val pending = testResult(patient)
            results.enter(lab.bench, pending, "HB", version = 1, value = "9.0").andExpect {
                jsonPath("$.results[0].value.delta") { doesNotExist() }
            }
            results.validate(lab.bench, first, version = 2).andExpect { status { isOk() } }

            val second = testResult(patient)
            results.enter(lab.bench, second, "HB", version = 1, value = "9.0").andExpect {
                status { isOk() }
                jsonPath("$.results[0].value.flag") { value("low") }
                jsonPath("$.results[0].value.delta.previousValue") { value("13.0") }
                jsonPath("$.results[0].value.delta.previousCollectedAt") { exists() }
                jsonPath("$.results[0].value.delta.maxChange") { value("2.0") }
                jsonPath("$.results[0].value.delta.maxPercent") { value(20) }
                jsonPath("$.results[0].value.delta.withinDays") { value(30) }
                jsonPath("$.results[0].value.delta.failed") { value(true) }
                jsonPath("$.reviewNeeded") { value(true) }
            }
            results.enter(lab.bench, second, "HB", version = 2, value = "12.5", reason = "Rerun after mixing").andExpect {
                jsonPath("$.results[0].value.delta.previousValue") { value("13.0") }
                jsonPath("$.results[0].value.delta.failed") { value(false) }
                jsonPath("$.results[0].revisions[0].delta.failed") { value(true) }
                jsonPath("$.reviewNeeded") { value(false) }
            }
            val worklist =
                mvc
                    .get("/api/v1/results/test-results?status=to-validate") { with(lab.bench) }
                    .andReturn()
                    .response.contentAsString
            JsonPath.read<List<Boolean>>(worklist, "$.items[?(@.id == '$second')].reviewNeeded") shouldBe listOf(false)

            // Another patient's value isn't compared with this one's.
            val other = testResult(labs.patient(desk))
            results.enter(lab.bench, other, "HB", version = 1, value = "8.0").andExpect {
                jsonPath("$.results[0].value.delta") { doesNotExist() }
            }
        }

        @Test
        @Verifies("REQ-RSLT-012", "REQ-IDEN-012")
        fun `the last value of a record merged with the patient's is compared with too`() {
            val lab = results.lab()
            val test = labs.pricedTest(lab.tenant, "DLT", DLT_PAISE, parameters = TestCatalog.DELTA_HAEMOGLOBIN)
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val kept = labs.patient(desk)
            val duplicate = labs.patient(desk)

            fun testResult(of: UUID): UUID {
                val tube = instruments.acceptedSample(lab.tenant, test, patient = of)
                return results.await(lab.bench, tube.sampleId, count = 1).getValue("DLT")
            }

            val earlier = testResult(duplicate)
            results.enter(lab.bench, earlier, "HB", version = 1, value = "13.0").andExpect { status { isOk() } }
            results.validate(lab.bench, earlier, version = 2).andExpect { status { isOk() } }
            labs.merge(labs.staff(lab.tenant, StandardRole.LAB_ADMIN), kept, duplicate)

            results.enter(lab.bench, testResult(kept), "HB", version = 1, value = "9.0").andExpect {
                status { isOk() }
                jsonPath("$.results[0].value.delta.previousValue") { value("13.0") }
                jsonPath("$.results[0].value.delta.failed") { value(true) }
            }
        }

        private companion object {
            const val DLT_PAISE = 20_000L
        }
    }

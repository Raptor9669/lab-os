package com.labos.results.internal.web

import com.labos.test.IntegrationTest
import com.labos.test.TestCatalog
import com.labos.test.TestInstruments
import com.labos.test.TestLabs
import com.labos.test.TestResults
import com.labos.testkit.Verifies
import io.kotest.matchers.collections.shouldContainExactly
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired

/** Calculated parameters (ADR-071). An invented formula on placeholder ranges, and an invented patient. */
@IntegrationTest
internal class CalculationsApiTest
    @Autowired
    constructor(
        private val labs: TestLabs,
        private val instruments: TestInstruments,
        private val results: TestResults,
    ) {
        @Test
        @Verifies("REQ-CATL-011", "REQ-RSLT-013")
        fun `a calculated value is worked out once its inputs have values, records its formula, and takes no value by hand`() {
            val lab = results.lab()
            val test = labs.pricedTest(lab.tenant, "CALC", CALC_PAISE, parameters = TestCatalog.CALCULATED_RATIO)
            val tube = instruments.acceptedSample(lab.tenant, test)
            val id = results.await(lab.bench, tube.sampleId, count = 1).getValue("CALC")

            results.enter(lab.bench, id, "A", version = 1, value = "12.0").andExpect {
                status { isOk() }
                jsonPath("$.results[2].formula") { value("{A} / {B} * 10") }
                jsonPath("$.results[2].value") { doesNotExist() }
                jsonPath("$.status") { value("in-process") }
            }
            results.enter(lab.bench, id, "R", version = 2, value = "30").andExpect {
                status { isBadRequest() }
                jsonPath("$.errors[0].field") { value("value") }
                jsonPath("$.errors[0].code") { value("Calculated") }
            }
            results.enter(lab.bench, id, "B", version = 2, value = "4.00").andExpect {
                status { isOk() }
                jsonPath("$.status") { value("to-validate") }
                jsonPath("$.results[2].value.value") { value("30") }
                jsonPath("$.results[2].value.reportedValue") { value("30.0") }
                jsonPath("$.results[2].value.flag") { value("normal") }
                jsonPath("$.results[2].value.source") { value("calculated") }
                jsonPath("$.results[2].value.formula") { value("{A} / {B} * 10") }
                jsonPath("$.results[2].value.recordedBy") { exists() }
            }
            results.enter(lab.bench, id, "B", version = 3, value = "8.00", reason = "Rerun after mixing").andExpect {
                jsonPath("$.results[2].value.reportedValue") { value("15.0") }
                jsonPath("$.results[2].value.flag") { value("low") }
                jsonPath("$.results[2].value.reason") { value("A value it is calculated from changed") }
                jsonPath("$.results[2].revisions.length()") { value(2) }
            }
            results.enter(lab.bench, id, "B", version = 4, value = "0", reason = "Rerun again").andExpect {
                jsonPath("$.results[2].value.reportedValue") { value("Not calculable") }
                jsonPath("$.results[2].value.flag") { value("not-numeric") }
                jsonPath("$.reviewNeeded") { value(true) }
            }
            labs.audited(lab.tenant, "results") shouldContainExactly
                listOf(
                    "results.result.entered",
                    "results.result.entered",
                    "results.result.calculated",
                    "results.result.entered",
                    "results.result.calculated",
                    "results.result.entered",
                    "results.result.calculated",
                )
        }

        private companion object {
            const val CALC_PAISE = 30_000L
        }
    }

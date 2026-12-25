package com.labos.results.internal.web

import com.jayway.jsonpath.JsonPath
import com.labos.identity.Sex
import com.labos.orders.VisitId
import com.labos.orders.Visits
import com.labos.platform.IST
import com.labos.platform.StandardRole
import com.labos.test.IntegrationTest
import com.labos.test.ResultsLab
import com.labos.test.TestCatalog
import com.labos.test.TestInstruments
import com.labos.test.TestLabs
import com.labos.test.TestResults
import com.labos.test.TestResults.Companion.TEST_RESULTS
import com.labos.test.asSystem
import com.labos.test.csrfToken
import com.labos.testkit.Verifies
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import org.hamcrest.Matchers.contains
import org.hamcrest.Matchers.containsInAnyOrder
import org.hamcrest.Matchers.equalTo
import org.hamcrest.Matchers.everyItem
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.request.RequestPostProcessor
import tools.jackson.databind.json.JsonMapper
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.UUID

/** The bench's worklist, entering values, and technical validation (ADR-044). Placeholder ranges, invented patients. */
@IntegrationTest
internal class ResultsApiTest
    @Autowired
    constructor(
        private val mvc: MockMvc,
        private val labs: TestLabs,
        private val instruments: TestInstruments,
        private val results: TestResults,
        private val catalog: TestCatalog,
        private val visits: Visits,
        private val json: JsonMapper,
    ) {
        @Test
        @Verifies("REQ-RSLT-001", "REQ-RSLT-007")
        fun `an accepted sample's tests wait on the worklist, each with a result for every parameter its version measures`() {
            val lab = results.lab()
            val tube = instruments.acceptedSample(lab.tenant, lab.cbc, lab.abo)
            val tests = results.await(lab.bench, tube.sampleId, count = 2)

            val body = mvc.get(TEST_RESULTS) { with(lab.bench) }.andReturn().response.contentAsString
            val cbc = "$.items[?(@.testCode == 'CBC')]"
            JsonPath.read<List<String>>(body, "$cbc.status") shouldContainExactly listOf("in-process")
            JsonPath.read<List<Int>>(body, "$cbc.parameters") shouldContainExactly listOf(2)
            JsonPath.read<List<Int>>(body, "$cbc.values") shouldContainExactly listOf(0)
            JsonPath.read<List<String>>(body, "$cbc.patientSex") shouldContainExactly listOf("female")
            JsonPath.read<List<String>>(body, "$cbc.testName") shouldContainExactly listOf("Test CBC")
            JsonPath.read<List<String>>(body, "$cbc.patientName") shouldContainExactly listOf("Test Patient")
            val visit = UUID.fromString(JsonPath.read<List<String>>(body, "$cbc.visitId").single())
            val birthDate =
                lab.tenant.asSystem {
                    visits.find(VisitId(visit))
                }!!.also { it.patientSex shouldBe Sex.FEMALE }.patientBirthDate
            JsonPath.read<List<Int>>(body, "$cbc.patientAgeDays") shouldContainExactly
                listOf(ChronoUnit.DAYS.between(birthDate, LocalDate.now(IST)).toInt())

            mvc.get("$TEST_RESULTS/${tests.getValue("CBC")}") { with(lab.bench) }.andExpect {
                status { isOk() }
                header { string("ETag", "\"1\"") }
                jsonPath("$.results[*].code") { value(contains("HB", "TLC")) }
                jsonPath("$.results[*].unit") { value(contains("g/dL", "10*3/uL")) }
                jsonPath("$.results[0].value") { doesNotExist() }
                // Before a value is in, the bench sees the range it will be flagged against.
                jsonPath("$.results[0].range.low") { value("12.0") }
                jsonPath("$.results[0].range.high") { value("15.5") }
                jsonPath("$.collectedAt") { exists() }
            }
            mvc.get("$TEST_RESULTS/${tests.getValue("ABO")}") { with(labs.staff(lab.tenant, StandardRole.LAB_ADMIN)) }.andExpect {
                status { isOk() }
                jsonPath("$.results[0].unit") { doesNotExist() }
                jsonPath("$.results[0].range") { doesNotExist() }
            }
            mvc.get(TEST_RESULTS) { with(labs.staff(lab.tenant, StandardRole.FRONT_DESK)) }.andExpect { status { isForbidden() } }
            val stranger = labs.tenants.create()
            mvc.get(TEST_RESULTS) {
                with(labs.staff(stranger, StandardRole.TECHNOLOGIST))
            }.andExpect { jsonPath("$.items.length()") { value(0) } }
            mvc.get("$TEST_RESULTS/${tests.getValue("CBC")}") { with(labs.staff(stranger, StandardRole.TECHNOLOGIST)) }.andExpect {
                status { isNotFound() }
            }
        }

        @Test
        @Verifies("REQ-RSLT-024")
        fun `an urgent visit's test is marked and comes first on the worklist, though accepted later`() {
            val lab = results.lab()
            val routine = instruments.acceptedSample(lab.tenant, lab.cbc)
            val urgent = instruments.acceptedSample(lab.tenant, lab.cbc, priority = "urgent")
            results.await(lab.bench, routine.sampleId, count = 1)
            val test = results.await(lab.bench, urgent.sampleId, count = 1).getValue("CBC")

            mvc.get(TEST_RESULTS) { with(lab.bench) }.andExpect {
                status { isOk() }
                jsonPath("$.items[*].sampleId") { value(contains(urgent.sampleId, routine.sampleId)) }
                jsonPath("$.items[0].urgent") { value(true) }
                jsonPath("$.items[1].urgent") { doesNotExist() }
            }
            mvc.get("$TEST_RESULTS/$test") { with(lab.bench) }.andExpect { jsonPath("$.urgent") { value(true) } }
        }

        @Test
        @Verifies("REQ-RSLT-037")
        fun `the worklist shows one department's tests, and says when it lists all there are`() {
            val lab = results.lab()
            val urine = labs.pricedTest(lab.tenant, "URINE", 10_000, tube = "urine", department = "clinical_pathology")
            val blood = instruments.acceptedSample(lab.tenant, lab.cbc)
            val other = instruments.acceptedSample(lab.tenant, urine)
            results.await(lab.bench, blood.sampleId, count = 1)
            results.await(lab.bench, other.sampleId, count = 1)

            mvc.get("$TEST_RESULTS?department=clinical_pathology") { with(lab.bench) }.andExpect {
                status { isOk() }
                jsonPath("$.items[*].testCode") { value(contains("URINE")) }
                jsonPath("$.more") { value(false) }
            }
            mvc.get("$TEST_RESULTS?department=microbiology") { with(lab.bench) }.andExpect { jsonPath("$.items.length()") { value(0) } }
            mvc.get("$TEST_RESULTS?department=unknown") { with(lab.bench) }.andExpect { status { isBadRequest() } }
        }

        @Test
        @Verifies("REQ-RSLT-038", "REQ-CATL-022")
        fun `a value no one can have isn't entered, and the form knows what is possible`() {
            val lab = results.lab()
            val test = labs.pricedTest(lab.tenant, "BOUND", CARD_PAISE, parameters = TestCatalog.BOUNDED_HAEMOGLOBIN)
            val tube = instruments.acceptedSample(lab.tenant, test)
            val bound = results.await(lab.bench, tube.sampleId, count = 1).getValue("BOUND")

            mvc.get("$TEST_RESULTS/$bound") { with(lab.bench) }.andExpect {
                jsonPath("$.results[0].possible.low") { value("1.0") }
                jsonPath("$.results[0].possible.high") { value("30.0") }
            }
            results.enter(lab.bench, bound, "HB", version = 1, value = "131").andExpect {
                status { isBadRequest() }
                jsonPath("$.code") { value("RESULTS_VALUE_INVALID") }
                jsonPath("$.errors[0].field") { value("value") }
                jsonPath("$.errors[0].code") { value("Impossible") }
            }
            // Nothing was kept, so the version is still the first.
            results.enter(lab.bench, bound, "HB", version = 1, value = "13.1").andExpect { status { isOk() } }
            // A diluted value is judged as it is reported, after its factor.
            results
                .enter(lab.bench, bound, "HB", version = 2, value = "7", reason = "Diluted", repeat = "dilution", dilutionFactor = 5)
                .andExpect {
                    status { isBadRequest() }
                    jsonPath("$.errors[0].code") { value("Impossible") }
                }
        }

        @Test
        @Verifies("REQ-RSLT-014")
        fun `the worklist finds a sample's tests by its sample ID`() {
            val lab = results.lab()
            val first = instruments.acceptedSample(lab.tenant, lab.cbc)
            val second = instruments.acceptedSample(lab.tenant, lab.cbc, lab.abo)
            results.await(lab.bench, first.sampleId, count = 1)
            results.await(lab.bench, second.sampleId, count = 2)

            mvc.get("$TEST_RESULTS?sampleId=${second.sampleId}") { with(lab.bench) }.andExpect {
                status { isOk() }
                jsonPath("$.items[*].sampleId") { value(everyItem(equalTo(second.sampleId))) }
                jsonPath("$.items[*].testCode") { value(containsInAnyOrder("CBC", "ABO")) }
            }
            mvc.get("$TEST_RESULTS?sampleId=${second.sampleId}&status=validated") { with(lab.bench) }.andExpect {
                jsonPath("$.items.length()") { value(0) }
            }
            mvc.get("$TEST_RESULTS?sampleId=12345") { with(lab.bench) }.andExpect {
                status { isBadRequest() }
                jsonPath("$.code") { value("PLATFORM_INVALID_REQUEST") }
                jsonPath("$.errors[0].field") { value("sampleId") }
                jsonPath("$.errors[0].code") { value("Pattern") }
            }
        }

        @Test
        @Verifies("REQ-RSLT-002", "REQ-RSLT-003")
        fun `each value entered is a revision, reported and flagged, and one that replaces a value needs a reason`() {
            val lab = results.lab()
            val tube = instruments.acceptedSample(lab.tenant, lab.cbc)
            val cbc = results.await(lab.bench, tube.sampleId, count = 1).getValue("CBC")

            results.enter(lab.bench, cbc, "HB", version = 1, value = "11.96").andExpect {
                status { isOk() }
                header { string("ETag", "\"2\"") }
                jsonPath("$.status") { value("in-process") }
                jsonPath("$.results[0].value.reportedValue") { value("12.0") }
                jsonPath("$.results[0].value.flag") { value("normal") }
                jsonPath("$.results[0].value.range.low") { value("12.0") }
                jsonPath("$.results[0].value.range.high") { value("15.5") }
                jsonPath("$.results[0].value.source") { value("manual") }
                jsonPath("$.results[0].value.recordedBy") { exists() }
            }
            results.enter(lab.bench, cbc, "TLC", version = 2, value = "11.006").andExpect {
                jsonPath("$.status") { value("to-validate") }
                jsonPath("$.results[1].value.reportedValue") { value("11.01") }
                jsonPath("$.results[1].value.flag") { value("high") }
                jsonPath("$.flagged") { value(1) }
                jsonPath("$.reviewNeeded") { value(true) }
            }
            results.enter(lab.bench, cbc, "HB", version = 3, value = "11.4").andExpect {
                status { isBadRequest() }
                jsonPath("$.code") { value("RESULTS_VALUE_INVALID") }
                jsonPath("$.errors[0].field") { value("reason") }
            }
            results.enter(lab.bench, cbc, "HB", version = 2, value = "11.4", reason = "Rerun after mixing").andExpect {
                status { isPreconditionFailed() }
            }
            results.enter(lab.bench, cbc, "HB", version = 3, value = "11.4", reason = "Rerun after mixing").andExpect {
                status { isOk() }
                jsonPath("$.results[0].value.flag") { value("low") }
                jsonPath("$.results[0].revisions[*].value") { value(contains("11.96", "11.4")) }
                jsonPath("$.results[0].revisions[1].reason") { value("Rerun after mixing") }
                jsonPath("$.results[0].revisions[0].reason") { doesNotExist() }
            }
            results.enter(labs.staff(lab.tenant, StandardRole.LAB_ADMIN), cbc, "HB", version = 4, value = "11.5", reason = "No").andExpect {
                status { isForbidden() }
            }
            labs.audited(lab.tenant, "results") shouldContainExactly List(3) { "results.result.entered" }
        }

        @Test
        @Verifies("REQ-RSLT-011")
        fun `a rerun keeps the value it replaces, and a dilution is reported as its reading times its factor, which is kept`() {
            val lab = results.lab()
            val tube = instruments.acceptedSample(lab.tenant, lab.cbc)
            val cbc = results.await(lab.bench, tube.sampleId, count = 1).getValue("CBC")

            results.enter(lab.bench, cbc, "TLC", version = 1, value = "9.1", repeat = "rerun").andExpect {
                status { isBadRequest() }
                jsonPath("$.errors[0].field") { value("repeat") }
                jsonPath("$.errors[0].code") { value("NothingToRepeat") }
            }
            results.enter(lab.bench, cbc, "TLC", version = 1, value = "9.1").andExpect { status { isOk() } }
            results.enter(lab.bench, cbc, "TLC", version = 2, value = "9.4", reason = "Clot suspected", repeat = "rerun").andExpect {
                status { isOk() }
                jsonPath("$.results[1].revisions[0].kind") { value("entry") }
                jsonPath("$.results[1].revisions[1].kind") { value("rerun") }
                jsonPath("$.results[1].revisions[1].value") { value("9.4") }
                jsonPath("$.results[1].revisions[0].value") { value("9.1") }
            }
            results.enter(lab.bench, cbc, "TLC", version = 3, value = "1.25", reason = "Above linearity", repeat = "dilution").andExpect {
                status { isBadRequest() }
                jsonPath("$.errors[0].field") { value("dilutionFactor") }
                jsonPath("$.errors[0].code") { value("Required") }
            }
            results
                .enter(
                    lab.bench,
                    cbc,
                    "TLC",
                    version = 3,
                    value = "1.25",
                    reason = "Above linearity",
                    repeat = "dilution",
                    dilutionFactor = 10,
                )
                .andExpect {
                    status { isOk() }
                    jsonPath("$.results[1].value.kind") { value("dilution") }
                    jsonPath("$.results[1].value.value") { value("1.25") }
                    jsonPath("$.results[1].value.dilutionFactor") { value(10) }
                    jsonPath("$.results[1].value.reportedValue") { value("12.50") }
                    jsonPath("$.results[1].value.flag") { value("high") }
                    jsonPath("$.results[1].revisions.length()") { value(3) }
                }
            labs.audited(lab.tenant, "results") shouldContainExactly List(3) { "results.result.entered" }
        }

        @Test
        @Verifies("REQ-CATL-008", "REQ-RSLT-008")
        fun `an answer is chosen from the version's list and flagged by it, and a narrative keeps its lines`() {
            val lab = results.lab()
            val card = labs.pricedTest(lab.tenant, "CARD", CARD_PAISE, parameters = TestCatalog.RAPID_CARD)
            val tube = instruments.acceptedSample(lab.tenant, card)
            val id = results.await(lab.bench, tube.sampleId, count = 1).getValue("CARD")
            mvc.get("$TEST_RESULTS/$id") { with(lab.bench) }.andExpect {
                jsonPath("$.results[0].answers[*].label") { value(contains("Positive", "Negative")) }
                jsonPath("$.results[0].answers[0].abnormal") { value(true) }
                jsonPath("$.results[1].narrative") { value(true) }
            }

            results.enter(lab.bench, id, "CARD", version = 1, value = "Weak").andExpect {
                status { isBadRequest() }
                jsonPath("$.errors[0].field") { value("value") }
                jsonPath("$.errors[0].code") { value("Answer") }
            }
            results.enter(lab.bench, id, "CARD", version = 1, value = " negative ").andExpect {
                status { isOk() }
                jsonPath("$.results[0].value.reportedValue") { value("Negative") }
                jsonPath("$.results[0].value.flag") { value("normal") }
            }
            val long = "Invented finding. ".repeat(LONG_NARRATIVE_REPEATS).trim()
            results.enter(lab.bench, id, "NOTES", version = 2, value = long).andExpect {
                status { isOk() }
                jsonPath("$.results[1].value.reportedValue") { value(long) }
            }
            results.enter(lab.bench, id, "NOTES", version = 3, value = "Line one\r\nLine two", reason = "Rewritten").andExpect {
                status { isOk() }
                jsonPath("$.results[1].value.reportedValue") { value("Line one\nLine two") }
                jsonPath("$.results[1].value.flag") { doesNotExist() }
            }
        }

        @Test
        @Verifies("REQ-RSLT-005", "REQ-ORDR-014")
        fun `a test is validated only with every value in, at the version seen, and then takes no more values`() {
            val lab = results.lab()
            val tube = instruments.acceptedSample(lab.tenant, lab.cbc)
            val cbc = results.await(lab.bench, tube.sampleId, count = 1).getValue("CBC")
            val visit =
                UUID.fromString(
                    JsonPath.read(mvc.get("$TEST_RESULTS/$cbc") { with(lab.bench) }.andReturn().response.contentAsString, "$.visitId"),
                )
            results.enter(lab.bench, cbc, "HB", version = 1, value = "11.4").andExpect { status { isOk() } }
            labs.itemStatuses(lab.bench, visit) shouldBe listOf("in_process")
            results.validate(lab.bench, cbc, version = 2).andExpect {
                status { isUnprocessableContent() }
                jsonPath("$.code") { value("RESULTS_VALUES_MISSING") }
            }
            results.enter(lab.bench, cbc, "TLC", version = 2, value = "7.50").andExpect { status { isOk() } }
            labs.itemStatuses(lab.bench, visit) shouldBe listOf("resulted")
            results.validate(labs.staff(lab.tenant, StandardRole.LAB_ADMIN), cbc, version = 3).andExpect { status { isForbidden() } }

            results.validate(lab.bench, cbc, version = 2).andExpect { status { isPreconditionFailed() } }
            results.validate(lab.bench, cbc, version = 3).andExpect {
                status { isOk() }
                header { string("ETag", "\"4\"") }
                jsonPath("$.status") { value("validated") }
                jsonPath("$.validatedBy") { exists() }
            }
            results.validate(lab.bench, cbc, version = 3).andExpect {
                status { isOk() }
                header { string("ETag", "\"4\"") }
            }
            results.enter(lab.bench, cbc, "HB", version = 4, value = "11.6", reason = "Late").andExpect {
                status { isUnprocessableContent() }
                jsonPath("$.code") { value("RESULTS_TEST_VALIDATED") }
            }
            labs.itemStatuses(lab.bench, visit) shouldBe listOf("technically_validated")
            mvc.get(TEST_RESULTS) { with(lab.bench) }.andExpect { jsonPath("$.items.length()") { value(0) } }
            mvc.get("$TEST_RESULTS?status=validated") { with(lab.bench) }.andExpect { jsonPath("$.items[0].id") { value(cbc.toString()) } }
            labs.audited(lab.tenant, "results") shouldContainExactly
                listOf("results.result.entered", "results.result.entered", "results.test-result.validated")
        }

        @Test
        @Verifies("REQ-RSLT-006")
        fun `tests are validated together only when every value is normal, all or none`() {
            val lab = results.lab()
            val normal = tested(lab, "13.0", "7.50")
            val low = tested(lab, "9.0", "7.50")
            val group =
                instruments.acceptedSample(lab.tenant, lab.abo).let { tube ->
                    results.await(lab.bench, tube.sampleId, count = 1).getValue("ABO").also {
                        results.enter(lab.bench, it, "ABO", version = 1, value = "B Positive").andExpect { status { isOk() } }
                    }
                }

            validateAll(lab.bench, normal to 3, low to 3).andExpect {
                status { isUnprocessableContent() }
                jsonPath("$.code") { value("RESULTS_REVIEW_NEEDED") }
            }
            validateAll(lab.bench, group to 2).andExpect { jsonPath("$.code") { value("RESULTS_REVIEW_NEEDED") } }
            validateAll(lab.bench, normal to 2).andExpect { status { isPreconditionFailed() } }
            validateAll(lab.bench, normal to 3, normal to 3).andExpect {
                status { isBadRequest() }
                jsonPath("$.code") { value("RESULTS_BATCH_INVALID") }
            }
            mvc.get("$TEST_RESULTS/$normal") { with(lab.bench) }.andExpect { jsonPath("$.status") { value("to-validate") } }

            validateAll(lab.bench, normal to 3).andExpect {
                status { isOk() }
                jsonPath("$.items[0].status") { value("validated") }
                jsonPath("$.items[0].reviewNeeded") { value(false) }
            }
            validateAll(lab.bench, normal to 3).andExpect { status { isOk() } }
            results.validate(lab.bench, low, version = 3).andExpect { jsonPath("$.status") { value("validated") } }
            results.validate(lab.bench, group, version = 2).andExpect { jsonPath("$.status") { value("validated") } }
        }

        @Test
        @Verifies("REQ-RSLT-032")
        fun `a parameter that can't be measured says why, and the test is validated on its own`() {
            val lab = results.lab()
            val tube = instruments.acceptedSample(lab.tenant, lab.cbc)
            val cbc = results.await(lab.bench, tube.sampleId, count = 1).getValue("CBC")
            results.notMeasurable(lab.bench, cbc, "TLC", version = 1, why = "clotted", more = mapOf("value" to "7.5")).andExpect {
                status { isBadRequest() }
                jsonPath("$.errors[0].code") { value("NotAlone") }
            }
            results.notMeasurable(lab.bench, cbc, "TLC", version = 1, why = "clotted").andExpect {
                status { isOk() }
                jsonPath("$.results[1].value.reportedValue") { value("Not measurable: sample clotted") }
                jsonPath("$.results[1].value.flag") { value("not-measurable") }
                jsonPath("$.results[1].value.notMeasurable") { value("clotted") }
                jsonPath("$.results[1].value.range") { doesNotExist() }
            }
            results.enter(lab.bench, cbc, "HB", version = 2, value = "13.0").andExpect {
                jsonPath("$.status") { value("to-validate") }
                jsonPath("$.reviewNeeded") { value(true) }
            }
            validateAll(lab.bench, cbc to 3).andExpect { jsonPath("$.code") { value("RESULTS_REVIEW_NEEDED") } }
            results.validate(lab.bench, cbc, version = 3).andExpect { jsonPath("$.status") { value("validated") } }
        }

        @Test
        @Verifies("REQ-RSLT-033")
        fun `values of another sample are withdrawn with a reason, stay in the history, and make way for the sample's own`() {
            val lab = results.lab()
            val tube = instruments.acceptedSample(lab.tenant, lab.cbc)
            val cbc = results.await(lab.bench, tube.sampleId, count = 1).getValue("CBC")
            results.withdraw(lab.bench, cbc, version = 1, reason = "Tubes swapped").andExpect {
                status { isUnprocessableContent() }
                jsonPath("$.code") { value("RESULTS_NOTHING_TO_WITHDRAW") }
            }
            results.enter(lab.bench, cbc, "HB", version = 1, value = "9.0").andExpect { status { isOk() } }
            results.enter(lab.bench, cbc, "TLC", version = 2, value = "7.5").andExpect { status { isOk() } }
            results.withdraw(lab.bench, cbc, version = 3, reason = " ").andExpect {
                status { isBadRequest() }
                jsonPath("$.code") { value("RESULTS_WITHDRAWAL_INVALID") }
            }
            results.withdraw(lab.bench, cbc, version = 2, reason = "Tubes swapped").andExpect { status { isPreconditionFailed() } }
            results.withdraw(labs.staff(lab.tenant, StandardRole.FRONT_DESK), cbc, version = 3, reason = "Tubes swapped").andExpect {
                status { isForbidden() }
            }
            results.withdraw(lab.bench, cbc, version = 3, reason = "Tubes swapped").andExpect {
                status { isOk() }
                header { string("ETag", "\"4\"") }
                jsonPath("$.status") { value("in-process") }
                jsonPath("$.values") { value(0) }
                jsonPath("$.results[0].value") { doesNotExist() }
                jsonPath("$.results[0].revisions[0].reportedValue") { value("9.0") }
                jsonPath("$.results[0].revisions[0].withdrawn.reason") { value("Tubes swapped") }
            }

            results.enter(lab.bench, cbc, "HB", version = 4, value = "13.0").andExpect {
                status { isOk() }
                jsonPath("$.results[0].value.reportedValue") { value("13.0") }
                jsonPath("$.results[0].revisions.length()") { value(2) }
            }
            results.enter(lab.bench, cbc, "TLC", version = 5, value = "7.5").andExpect { status { isOk() } }
            results.validate(lab.bench, cbc, version = 6).andExpect { jsonPath("$.status") { value("validated") } }
            results.withdraw(lab.bench, cbc, version = 7, reason = "Tubes swapped").andExpect {
                jsonPath("$.code") { value("RESULTS_TEST_VALIDATED") }
            }
            labs.audited(lab.tenant, "results").filter { it == "results.test-result.values-withdrawn" } shouldHaveSize 1
        }

        /** A blood count of a new accepted sample, with [hb] and [tlc] entered: at version 3. */
        private fun tested(
            lab: ResultsLab,
            hb: String,
            tlc: String,
        ): UUID {
            val tube = instruments.acceptedSample(lab.tenant, lab.cbc)
            val cbc = results.await(lab.bench, tube.sampleId, count = 1).getValue("CBC")
            results.enter(lab.bench, cbc, "HB", version = 1, value = hb).andExpect { status { isOk() } }
            results.enter(lab.bench, cbc, "TLC", version = 2, value = tlc).andExpect { status { isOk() } }
            return cbc
        }

        private fun validateAll(
            staff: RequestPostProcessor,
            vararg seen: Pair<UUID, Int>,
        ) = mvc.post("/api/v1/results/validations") {
            with(staff)
            with(csrfToken())
            contentType = MediaType.APPLICATION_JSON
            content =
                json.writeValueAsString(mapOf("items" to seen.map { (id, version) -> mapOf("testResultId" to id, "version" to version) }))
        }

        private companion object {
            const val CARD_PAISE = 30_000L

            /** A narrative of about 1,000 characters, well past one line's 60. */
            const val LONG_NARRATIVE_REPEATS = 55
        }
    }

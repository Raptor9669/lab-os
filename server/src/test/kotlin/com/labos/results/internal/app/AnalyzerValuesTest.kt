package com.labos.results.internal.app

import com.jayway.jsonpath.JsonPath
import com.labos.astm.ControlText
import com.labos.astm.ResultLine
import com.labos.connect.AnalyzerMessageReceiver
import com.labos.connect.protocol.AnalyzerMessage
import com.labos.connect.protocol.HostQuery
import com.labos.instruments.events.InstrumentResultReceived
import com.labos.platform.Actor
import com.labos.platform.ActorContext
import com.labos.platform.DeviceId
import com.labos.platform.StandardRole
import com.labos.platform.TenantContext
import com.labos.specimen.SpecimenId
import com.labos.test.IntegrationTest
import com.labos.test.QcReading
import com.labos.test.TestAgent
import com.labos.test.TestCatalog
import com.labos.test.TestDevices
import com.labos.test.TestInstruments
import com.labos.test.TestLabs
import com.labos.test.TestQuality
import com.labos.test.TestResults
import com.labos.test.TestResults.Companion.TEST_RESULTS
import com.labos.test.TestTenant
import com.labos.test.asSystem
import com.labos.test.csrfToken
import com.labos.testkit.Verifies
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.test.context.event.ApplicationEvents
import org.springframework.test.context.event.RecordApplicationEvents
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.put
import org.springframework.test.web.servlet.request.RequestPostProcessor
import org.springframework.transaction.support.TransactionTemplate
import java.time.Duration
import java.time.Instant
import java.util.UUID

/**
 * Values a live analyzer sends become revisions of their results (ADR-044): reported and flagged
 * against the range used, recorded once however often they are announced, and never after the test
 * is validated. Invented samples, placeholder ranges.
 */
@IntegrationTest
@RecordApplicationEvents
internal class AnalyzerValuesTest
    @Autowired
    constructor(
        private val mvc: MockMvc,
        private val labs: TestLabs,
        private val catalog: TestCatalog,
        private val devices: TestDevices,
        private val instruments: TestInstruments,
        private val results: TestResults,
        private val quality: TestQuality,
        private val receiver: AnalyzerMessageReceiver,
        private val intake: TestResultIntake,
        private val transactions: TransactionTemplate,
    ) {
        @Autowired
        private lateinit var events: ApplicationEvents

        @Test
        @Verifies("REQ-RSLT-002", "REQ-RSLT-003", "REQ-RSLT-004", "REQ-RSLT-011", "REQ-RSLT-019")
        fun `an analyzer's values are revisions, a value in another unit blocks validation, and one after validation is kept out`() {
            val lab = setUp()
            val tube = instruments.acceptedSample(lab.tenant, lab.cbc)
            val cbc = results.await(lab.bench, tube.sampleId, count = 1).getValue("CBC")
            instruments.awaitAccepted(tube)

            receive(lab, result(1, tube.sampleId, "HGB", "9.8", "g/dL", "L"), result(2, tube.sampleId, "WBC", "7.5", "10^3/uL", "N"))
            var body = results.awaitDetails(lab.bench, cbc) { JsonPath.read<Int>(it, "$.values") == 2 }
            JsonPath.read<String>(body, "$.status") shouldBe "to-validate"
            JsonPath.read<String>(body, "$.results[0].value.reportedValue") shouldBe "9.8"
            JsonPath.read<String>(body, "$.results[0].value.flag") shouldBe "low"
            JsonPath.read<String>(body, "$.results[0].value.source") shouldBe "analyzer"
            JsonPath.read<String>(body, "$.results[0].value.analyzerId") shouldBe lab.analyzer.toString()
            JsonPath.read<String>(body, "$.results[0].value.analyzerFlags") shouldBe "L"
            JsonPath.read<String>(body, "$.results[1].value.flag") shouldBe "unit-mismatch"
            JsonPath.read<String>(body, "$.results[1].value.analyzerUnits") shouldBe "10^3/uL"
            JsonPath.read<Map<String, Any>>(body, "$.results[1].value").containsKey("range") shouldBe false
            results.validate(lab.bench, cbc, version = 3).andExpect {
                status { isUnprocessableContent() }
                jsonPath("$.code") { value("RESULTS_UNIT_MISMATCH") }
            }

            receive(lab, result(1, tube.sampleId, "HGB", "10.1", "g/dL", "L"))
            body = results.awaitDetails(lab.bench, cbc) { JsonPath.read<List<Any>>(it, "$.results[0].revisions").size == 2 }
            JsonPath.read<Boolean>(body, "$.results[0].analyzerRepeated") shouldBe true
            JsonPath.read<String>(body, "$.results[0].revisions[1].reason") shouldBe TestResultIntake.REPEATED
            JsonPath.read<String>(body, "$.results[0].revisions[0].kind") shouldBe "entry"
            JsonPath.read<String>(body, "$.results[0].revisions[1].kind") shouldBe "rerun"
            val announced = events.stream(InstrumentResultReceived::class.java).toList().last()
            lab.tenant.asSystem { intake.received(announced) }
            JsonPath.read<List<Any>>(details(lab, cbc), "$.results[0].revisions") shouldHaveSize 2

            results.enter(lab.bench, cbc, "TLC", version = 4, value = "7.50", reason = "Entered in the test's unit").andExpect {
                status { isOk() }
            }
            results.validate(lab.bench, cbc, version = 5).andExpect { jsonPath("$.status") { value("validated") } }
            receive(lab, result(1, tube.sampleId, "HGB", "11.0", "g/dL", "N"))
            val late = events.stream(InstrumentResultReceived::class.java).toList().last()
            lab.tenant.asSystem { intake.received(late) }
            lab.tenant.asSystem { intake.received(late) }
            body = details(lab, cbc)
            JsonPath.read<List<String>>(body, "$.results[0].revisions[*].value") shouldContainExactly listOf("9.8", "10.1")
            // A validated value is never changed: the late one is kept beside it, once, and audited.
            JsonPath.read<List<String>>(body, "$.results[0].lateValues[*].value") shouldContainExactly listOf("11.0")
            JsonPath.read<String>(body, "$.results[0].lateValues[0].analyzerUnits") shouldBe "g/dL"
            JsonPath.read<String>(body, "$.results[0].lateValues[0].analyzerId") shouldBe lab.analyzer.toString()
            JsonPath.read<Map<String, Any>>(body, "$.results[1]").containsKey("lateValues") shouldBe false
            labs.audited(lab.tenant, "results").filter { it == "results.result.recorded" } shouldHaveSize 3
            labs.audited(lab.tenant, "results").filter { it == "results.result.late-value-kept" } shouldHaveSize 1
        }

        @Test
        @Verifies("REQ-RSLT-038")
        fun `an analyzer's value no one can have is kept and flagged, opens no critical alert, and is never validated`() {
            val lab = setUp()
            val bounded = TestCatalog.BOUNDED_HAEMOGLOBIN + TestCatalog.parameter("TLC", "TLC", 2, TestCatalog.range("any", 4, 11))
            catalog.approveNewVersion(lab.tenant, lab.cbc, testVersion = 2, "Test CBC", bounded)
            val tube = instruments.acceptedSample(lab.tenant, lab.cbc)
            val cbc = results.await(lab.bench, tube.sampleId, count = 1).getValue("CBC")
            instruments.awaitAccepted(tube)

            receive(lab, result(1, tube.sampleId, "HGB", "131", "g/dL", "H"), result(2, tube.sampleId, "WBC", "7.5", "", "N"))
            val body = results.awaitDetails(lab.bench, cbc) { JsonPath.read<Int>(it, "$.values") == 2 }
            JsonPath.read<String>(body, "$.results[0].value.value") shouldBe "131"
            JsonPath.read<String>(body, "$.results[0].value.flag") shouldBe "impossible"
            JsonPath.read<Boolean>(body, "$.reviewNeeded") shouldBe true
            results.validate(lab.bench, cbc, version = 3).andExpect {
                status { isUnprocessableContent() }
                jsonPath("$.code") { value("RESULTS_IMPOSSIBLE_VALUE") }
            }
            labs.audited(lab.tenant, "results").none { it.startsWith("results.critical-alert") } shouldBe true

            results.enter(lab.bench, cbc, "HB", version = 3, value = "13.1", reason = "Read again").andExpect { status { isOk() } }
            results.validate(lab.bench, cbc, version = 4).andExpect { jsonPath("$.status") { value("validated") } }
        }

        @Test
        @Verifies("REQ-SPEC-016")
        fun `an analyzer's value for a sample rejected after acceptance is ignored`() {
            val lab = setUp()
            val tube = instruments.acceptedSample(lab.tenant, lab.cbc)
            val cbc = results.await(lab.bench, tube.sampleId, count = 1).getValue("CBC")
            instruments.awaitAccepted(tube)
            mvc
                .put("/api/v1/specimen/specimens/${tube.specimenId}/rejection") {
                    with(lab.bench)
                    with(csrfToken())
                    contentType = MediaType.APPLICATION_JSON
                    content = """{"reason":"clotted"}"""
                }.andExpect { status { isOk() } }

            receive(lab, result(1, tube.sampleId, "HGB", "9.8", "g/dL", "L"))
            val late = events.stream(InstrumentResultReceived::class.java).filter { it.tenantId == lab.tenant.tenantId }.toList().last()
            lab.tenant.asSystem { intake.received(late) }

            val body = details(lab, cbc)
            JsonPath.read<String>(body, "$.status") shouldBe "sample-rejected"
            JsonPath.read<Int>(body, "$.values") shouldBe 0
            labs.audited(lab.tenant, "results") shouldNotContain "results.result.recorded"
        }

        @Test
        @Verifies("REQ-RSLT-025")
        fun `a normal value an analyzer didn't send as final, or sent twice, is never validated with others`() {
            val lab = setUp()
            val preliminary = instruments.acceptedSample(lab.tenant, lab.cbc)
            val repeated = instruments.acceptedSample(lab.tenant, lab.cbc)
            val first = results.await(lab.bench, preliminary.sampleId, count = 1).getValue("CBC")
            val second = results.await(lab.bench, repeated.sampleId, count = 1).getValue("CBC")
            listOf(preliminary, repeated).forEach(instruments::awaitAccepted)

            receive(
                lab,
                result(1, preliminary.sampleId, "HGB", "13.1", "g/dL", "N", status = "P"),
                result(2, preliminary.sampleId, "WBC", "7.5", "", "N"),
            )
            var body = results.awaitDetails(lab.bench, first) { JsonPath.read<Int>(it, "$.values") == 2 }
            JsonPath.read<String>(body, "$.results[0].value.flag") shouldBe "normal"
            JsonPath.read<String>(body, "$.results[0].value.analyzerStatus") shouldBe "P"
            JsonPath.read<Boolean>(body, "$.results[0].value.analyzerUnsettled") shouldBe true
            JsonPath.read<String>(body, "$.results[1].value.analyzerStatus") shouldBe "F"
            JsonPath.read<Map<String, Any>>(body, "$.results[1].value").containsKey("analyzerUnsettled") shouldBe false
            JsonPath.read<Boolean>(body, "$.reviewNeeded") shouldBe true

            receive(lab, result(1, repeated.sampleId, "HGB", "13.0", "g/dL", "N"), result(2, repeated.sampleId, "WBC", "7.4", "", "N"))
            results.awaitDetails(lab.bench, second) { JsonPath.read<Int>(it, "$.values") == 2 }
            JsonPath.read<Boolean>(details(lab, second), "$.reviewNeeded") shouldBe false
            receive(lab, result(1, repeated.sampleId, "HGB", "13.2", "g/dL", "N"))
            body = results.awaitDetails(lab.bench, second) { JsonPath.read<List<Any>>(it, "$.results[0].revisions").size == 2 }
            JsonPath.read<String>(body, "$.results[0].value.flag") shouldBe "normal"
            JsonPath.read<Boolean>(body, "$.results[0].analyzerRepeated") shouldBe true
            JsonPath.read<Map<String, Any>>(body, "$.results[1]").containsKey("analyzerRepeated") shouldBe false
            JsonPath.read<Boolean>(body, "$.reviewNeeded") shouldBe true
        }

        @Test
        @Verifies("REQ-RSLT-030", "REQ-INST-016")
        fun `a value sent without a unit is compared with nothing, and entered by hand, unless its approved mapping says its unit`() {
            val lab = setUp()
            val tube = instruments.acceptedSample(lab.tenant, lab.cbc)
            val cbc = results.await(lab.bench, tube.sampleId, count = 1).getValue("CBC")
            instruments.awaitAccepted(tube)

            receive(lab, result(1, tube.sampleId, "HGB", "13.1", "", "N"), result(2, tube.sampleId, "WBC", "7.5", "", "N"))
            val body = results.awaitDetails(lab.bench, cbc) { JsonPath.read<Int>(it, "$.values") == 2 }
            JsonPath.read<List<String>>(body, "$.results[*].value.flag") shouldContainExactly listOf("unit-missing", "normal")
            JsonPath.read<Map<String, Any>>(body, "$.results[0].value").containsKey("range") shouldBe false
            JsonPath.read<Boolean>(body, "$.results[0].value.analyzerUnitMissing") shouldBe true
            JsonPath.read<Map<String, Any>>(body, "$.results[1].value").containsKey("analyzerUnitMissing") shouldBe false
            JsonPath.read<Int>(body, "$.flagged") shouldBe 1
            JsonPath.read<Boolean>(body, "$.reviewNeeded") shouldBe true
            mvc
                .post(VALIDATIONS) {
                    with(lab.bench)
                    with(csrfToken())
                    contentType = MediaType.APPLICATION_JSON
                    content = """{"items":[{"testResultId":"$cbc","version":3}]}"""
                }.andExpect { jsonPath("$.code") { value("RESULTS_UNIT_MISSING") } }
            results.validate(lab.bench, cbc, version = 3).andExpect {
                status { isUnprocessableContent() }
                jsonPath("$.code") { value("RESULTS_UNIT_MISSING") }
            }
            results.enter(lab.bench, cbc, "HB", version = 3, value = "13.1", reason = "Unit read on the analyzer").andExpect {
                status { isOk() }
                jsonPath("$.results[0].value.flag") { value("normal") }
            }
            results.validate(lab.bench, cbc, version = 4).andExpect { jsonPath("$.status") { value("validated") } }
        }

        @Test
        @Verifies("REQ-RSLT-006")
        fun `an analyzer's value that comes after one entered by hand is never validated unseen, however normal it looks`() {
            val lab = setUp()
            val tube = instruments.acceptedSample(lab.tenant, lab.cbc)
            val cbc = results.await(lab.bench, tube.sampleId, count = 1).getValue("CBC")
            instruments.awaitAccepted(tube)
            receive(lab, result(1, tube.sampleId, "HGB", "13.0", "g/dL", "N"))
            results.awaitDetails(lab.bench, cbc) { JsonPath.read<Int>(it, "$.values") == 1 }
            results.enter(lab.bench, cbc, "TLC", version = 2, value = "7.50").andExpect { status { isOk() } }
            results.enter(lab.bench, cbc, "HB", version = 3, value = "13.4", reason = "Clot seen; run again by hand").andExpect {
                status { isOk() }
                jsonPath("$.reviewNeeded") { value(false) }
            }

            // The analyzer sends the sample's value again: it is recorded, and the test now needs a look.
            receive(lab, result(1, tube.sampleId, "HGB", "13.1", "g/dL", "N"))
            val body = results.awaitDetails(lab.bench, cbc) { JsonPath.read<List<Any>>(it, "$.results[0].revisions").size == 3 }
            JsonPath.read<String>(body, "$.results[0].value.flag") shouldBe "normal"
            JsonPath.read<Boolean>(body, "$.results[0].afterHandEntry") shouldBe true
            JsonPath.read<Boolean>(body, "$.reviewNeeded") shouldBe true
            JsonPath.read<Int>(body, "$.flagged") shouldBe 1
            val version = JsonPath.read<Int>(body, "$.version")
            mvc.post("/api/v1/results/validations") {
                with(lab.bench)
                with(csrfToken())
                contentType = MediaType.APPLICATION_JSON
                content = """{"items":[{"testResultId":"$cbc","version":$version}]}"""
            }.andExpect { jsonPath("$.code") { value("RESULTS_REVIEW_NEEDED") } }

            // Looked at on its own, it can be validated; or the hand entry is made again, and stands.
            results.enter(lab.bench, cbc, "HB", version = version, value = "13.4", reason = "The hand count stands").andExpect {
                jsonPath("$.reviewNeeded") { value(false) }
                jsonPath("$.results[0].afterHandEntry") { doesNotExist() }
            }
        }

        @Test
        @Verifies("REQ-RSLT-008")
        fun `an analyzer's value outside the answer list blocks validation until one of the answers is entered`() {
            val lab = setUp()
            val card = labs.pricedTest(lab.tenant, "CARD", CARD_PAISE, parameters = TestCatalog.RAPID_CARD)
            val admin = labs.staff(lab.tenant, StandardRole.LAB_ADMIN)
            instruments.approvedMapping(
                admin,
                labs.staff(lab.tenant, StandardRole.SIGNATORY),
                lab.analyzer,
                "CRD",
                card,
                parameter = "CARD",
            )
            val tube = instruments.acceptedSample(lab.tenant, card)
            val id = results.await(lab.bench, tube.sampleId, count = 1).getValue("CARD")
            instruments.awaitAccepted(tube)

            receive(lab, result(1, tube.sampleId, "CRD", "Weak", "", ""))
            val body = results.awaitDetails(lab.bench, id) { JsonPath.read<Int>(it, "$.values") == 1 }
            JsonPath.read<String>(body, "$.results[0].value.reportedValue") shouldBe "Weak"
            JsonPath.read<String>(body, "$.results[0].value.flag") shouldBe "not-in-list"
            results.enter(lab.bench, id, "NOTES", version = 2, value = "Line one\nLine two").andExpect { status { isOk() } }
            results.validate(lab.bench, id, version = 3).andExpect {
                status { isUnprocessableContent() }
                jsonPath("$.code") { value("RESULTS_NOT_IN_LIST") }
            }

            results.enter(lab.bench, id, "CARD", version = 3, value = "positive", reason = "Read again by the bench").andExpect {
                status { isOk() }
                jsonPath("$.results[0].value.reportedValue") { value("Positive") }
                jsonPath("$.results[0].value.flag") { value("abnormal") }
            }
            results.validate(lab.bench, id, version = 4).andExpect { jsonPath("$.status") { value("validated") } }
        }

        @Test
        @Verifies("REQ-RSLT-001")
        fun `a sample's test results are made once, however often its acceptance or a result for it is announced`() {
            val lab = setUp()
            val tube = instruments.acceptedSample(lab.tenant, lab.cbc, lab.abo)
            results.await(lab.bench, tube.sampleId, count = 2)

            lab.tenant.asSystem {
                intake.accepted(SpecimenId(tube.specimenId))
                intake.accepted(SpecimenId(tube.specimenId))
            }

            val body = mvc.get(TEST_RESULTS) { with(lab.bench) }.andReturn().response.contentAsString
            JsonPath.read<List<String>>(body, "$.items[?(@.sampleId == '${tube.sampleId}')].testCode") shouldContainExactly
                listOf("CBC", "ABO")
        }

        @Test
        @Verifies("REQ-RSLT-015", "REQ-QUAL-005")
        fun `the QC gate holds a test whose value came from the analyzer while its QC violation is open`() {
            val lab = setUp()
            val signatory = labs.staff(lab.tenant, StandardRole.SIGNATORY)
            val level = quality.material(signatory, 1)
            quality.target(signatory, lab.analyzer, lab.cbc, level, mean = "13.0", sd = "0.2").andExpect { status { isCreated() } }
            val rejected = quality.run(lab.bench, lab.analyzer, lab.cbc, QcReading(level, "HB", "14.0")).andReturn().response
            val violation = UUID.fromString(JsonPath.read(rejected.contentAsString, "$.violationId"))
            val tube = instruments.acceptedSample(lab.tenant, lab.cbc, lab.abo)
            val tests = results.await(lab.bench, tube.sampleId, count = 2)
            instruments.awaitAccepted(tube)

            receive(lab, result(1, tube.sampleId, "HGB", "13.1", "g/dL", "N"), result(2, tube.sampleId, "WBC", "7.5", "10*3/uL", "N"))
            val cbc = tests.getValue("CBC")
            val body = results.awaitDetails(lab.bench, cbc) { JsonPath.read<Int>(it, "$.values") == 2 }
            JsonPath.read<Boolean>(body, "$.qcHeld") shouldBe true
            results.validate(lab.bench, cbc, version = 3).andExpect {
                status { isUnprocessableContent() }
                jsonPath("$.code") { value("RESULTS_QC_GATE_CLOSED") }
            }
            mvc.post(VALIDATIONS) {
                with(lab.bench)
                with(csrfToken())
                contentType = MediaType.APPLICATION_JSON
                content = """{"items":[{"testResultId":"$cbc","version":3}]}"""
            }.andExpect { jsonPath("$.code") { value("RESULTS_QC_GATE_CLOSED") } }
            // A value entered by hand records no analyzer, so the gate doesn't hold its test.
            val abo = tests.getValue("ABO")
            results.enter(lab.bench, abo, "ABO", version = 1, value = "O Positive").andExpect { jsonPath("$.qcHeld") { value(false) } }
            results.validate(lab.bench, abo, version = 2).andExpect { jsonPath("$.status") { value("validated") } }

            quality.run(lab.bench, lab.analyzer, lab.cbc, QcReading(level, "HB", "13.1")).andExpect {
                jsonPath("$.status") { value("accepted") }
            }
            quality.resolve(signatory, violation).andExpect { status { isOk() } }
            JsonPath.read<Boolean>(details(lab, cbc), "$.qcHeld") shouldBe false
            results.validate(lab.bench, cbc, version = 3).andExpect { jsonPath("$.status") { value("validated") } }
        }

        @Test
        @Verifies("REQ-RSLT-033", "REQ-INST-018")
        fun `an analyzer's values withdrawn from one sample are given to their own, and one in an approved spelling is compared`() {
            val lab = setUp()
            val wrong = instruments.acceptedSample(lab.tenant, lab.cbc)
            val right = instruments.acceptedSample(lab.tenant, lab.cbc)
            val mistaken = results.await(lab.bench, wrong.sampleId, count = 1).getValue("CBC")
            val meant = results.await(lab.bench, right.sampleId, count = 1).getValue("CBC")
            listOf(wrong, right).forEach(instruments::awaitAccepted)
            // The analyzer writes the unit its own way, which the signatory approved with the mapping.
            receive(lab, result(1, wrong.sampleId, "HGB", "13.1", "g/dL", "N"), result(2, wrong.sampleId, "WBC", "7.5", "10^9/L", "N"))
            var body = results.awaitDetails(lab.bench, mistaken) { JsonPath.read<Int>(it, "$.values") == 2 }
            JsonPath.read<List<String>>(body, "$.results[*].value.flag") shouldContainExactly listOf("normal", "normal")

            results.withdraw(lab.bench, mistaken, version = 3, reason = "Tubes swapped in the rack").andExpect { status { isOk() } }
            val queue = mvc.get(UNMATCHED) { with(lab.bench) }.andReturn().response.contentAsString
            JsonPath.read<List<String>>(queue, "$.items[*].result.code") shouldContainExactlyInAnyOrder listOf("HGB", "WBC")
            JsonPath.read<Map<String, Any>>(queue, "$.items[0].result").containsKey("takenBackAt") shouldBe true
            JsonPath.read<List<String>>(queue, "$.items[*].result.id").forEach { id ->
                mvc
                    .put("$UNMATCHED/$id/assignment") {
                        with(lab.bench)
                        with(csrfToken())
                        contentType = MediaType.APPLICATION_JSON
                        content = """{"sampleId":"${right.sampleId}"}"""
                    }.andExpect { status { isOk() } }
            }
            body = results.awaitDetails(lab.bench, meant) { JsonPath.read<Int>(it, "$.values") == 2 }
            JsonPath.read<List<String>>(body, "$.results[*].value.reportedValue") shouldContainExactly listOf("13.1", "7.50")
            JsonPath.read<Int>(details(lab, mistaken), "$.values") shouldBe 0
            // The rerun of the right tube is the test's first value that stands.
            receive(lab, result(1, wrong.sampleId, "HGB", "12.4", "g/dL", "N"))
            body = results.awaitDetails(lab.bench, mistaken) { JsonPath.read<Int>(it, "$.values") == 1 }
            JsonPath.read<Map<String, Any>>(body, "$.results[0]").containsKey("analyzerRepeated") shouldBe false
            labs.audited(lab.tenant, "instruments").filter { it == "instruments.result.taken-back" } shouldHaveSize 2
        }

        @Test
        @Verifies("REQ-QUAL-017")
        fun `a value measured with no QC that passed in time warns, or waits for one when the lab says so`() {
            val lab = setUp()
            val signatory = labs.staff(lab.tenant, StandardRole.SIGNATORY)
            val tube = instruments.acceptedSample(lab.tenant, lab.cbc)
            val cbc = results.await(lab.bench, tube.sampleId, count = 1).getValue("CBC")
            instruments.awaitAccepted(tube)
            receive(lab, result(1, tube.sampleId, "HGB", "13.1", "g/dL", "N"), result(2, tube.sampleId, "WBC", "7.5", "10*3/uL", "N"))
            val body = results.awaitDetails(lab.bench, cbc) { JsonPath.read<Int>(it, "$.values") == 2 }
            JsonPath.read<Boolean>(body, "$.qcMissing") shouldBe true
            JsonPath.read<Boolean>(body, "$.qcHeld") shouldBe false

            quality.require(signatory, "hold", withinHours = 8).andExpect { status { isOk() } }
            JsonPath.read<Boolean>(details(lab, cbc), "$.qcHeld") shouldBe true
            results.validate(lab.bench, cbc, version = 3).andExpect {
                status { isUnprocessableContent() }
                jsonPath("$.code") { value("RESULTS_QC_MISSING") }
            }
            val level = quality.material(signatory, 1)
            quality.target(signatory, lab.analyzer, lab.cbc, level, mean = "13.0", sd = "0.2").andExpect { status { isCreated() } }
            val now = Instant.now()
            quality.run(
                lab.bench,
                lab.analyzer,
                lab.cbc,
                QcReading(level, "HB", "13.0"),
                runAt = now.minus(Duration.ofHours(9)),
            ).andExpect {
                status { isCreated() }
            }
            JsonPath.read<Boolean>(details(lab, cbc), "$.qcHeld") shouldBe true
            quality.run(lab.bench, lab.analyzer, lab.cbc, QcReading(level, "HB", "13.1")).andExpect { status { isCreated() } }
            JsonPath.read<Map<String, Any>>(details(lab, cbc), "$").containsKey("qcMissing") shouldBe false
            results.validate(lab.bench, cbc, version = 3).andExpect { jsonPath("$.status") { value("validated") } }
        }

        private fun setUp(): AnalyzerLab {
            val lab = results.lab()
            val admin = labs.staff(lab.tenant, StandardRole.LAB_ADMIN)
            val signatory = labs.staff(lab.tenant, StandardRole.SIGNATORY)
            val agent = devices.agent(lab.tenant, admin)
            val analyzer = instruments.analyzer(admin, agent.deviceId)
            instruments.approvedMapping(admin, signatory, analyzer, "HGB", lab.cbc, parameter = "HB")
            instruments.approvedMapping(
                admin,
                signatory,
                analyzer,
                "WBC",
                lab.cbc,
                parameter = "TLC",
                unitWhenNone = "10*3/uL",
                unitSpellings = listOf("10^9/L"),
            )
            instruments.approveInterface(signatory, analyzer)
            return AnalyzerLab(lab.tenant, agent, analyzer, lab.cbc, lab.abo, lab.bench)
        }

        private fun details(
            lab: AnalyzerLab,
            id: UUID,
        ): String = mvc.get("$TEST_RESULTS/$id") { with(lab.bench) }.andReturn().response.contentAsString

        /** [lab]'s analyzer sends [results] in one message, through its device, received now. */
        private fun receive(
            lab: AnalyzerLab,
            vararg results: ResultLine,
        ) {
            val message =
                AnalyzerMessage.of(
                    lab.analyzer,
                    Instant.now(),
                    ControlText.read(FRAMES),
                    results.toList(),
                    listOf(HostQuery(2, results.first().sampleId, emptyList())),
                )
            TenantContext.runAs(lab.tenant.tenantId) {
                ActorContext.runAs(Actor.device(DeviceId(lab.agent.deviceId), lab.tenant.siteId)) {
                    transactions.executeWithoutResult { receiver.received(DeviceId(lab.agent.deviceId), UUID.randomUUID(), message) }
                }
            }
        }

        private fun result(
            record: Int,
            sampleId: String,
            code: String,
            value: String,
            units: String,
            flags: String,
            status: String = "F",
        ): ResultLine = ResultLine(record, sampleId, code, value, units, "", flags, status, "20261216093000", "", false)

        private data class AnalyzerLab(
            val tenant: TestTenant,
            val agent: TestAgent,
            val analyzer: UUID,
            val cbc: UUID,
            val abo: UUID,
            val bench: RequestPostProcessor,
        )

        private companion object {
            const val CARD_PAISE = 30_000L
            const val UNMATCHED = "/api/v1/instruments/unmatched-results"
            const val VALIDATIONS = "/api/v1/results/validations"
            const val FRAMES = "<ENQ><STX>1H|\\^&|||Synthetic<CR><ETX>3C<CR><LF><EOT>"
        }
    }

package com.labos.quality.internal.web

import com.jayway.jsonpath.JsonPath
import com.labos.platform.StandardRole
import com.labos.test.IntegrationTest
import com.labos.test.QcReading
import com.labos.test.TestDevices
import com.labos.test.TestInstruments
import com.labos.test.TestLabs
import com.labos.test.TestQuality
import com.labos.test.TestQuality.Companion.LEVEY_JENNINGS
import com.labos.test.TestQuality.Companion.MATERIALS
import com.labos.test.TestQuality.Companion.REQUIREMENT
import com.labos.test.TestQuality.Companion.RULE_SETS
import com.labos.test.TestQuality.Companion.RUNS
import com.labos.test.TestQuality.Companion.TARGETS
import com.labos.test.TestQuality.Companion.VIOLATIONS
import com.labos.test.TestResults
import com.labos.test.TestTenant
import com.labos.test.csrfToken
import com.labos.testkit.Verifies
import io.kotest.matchers.collections.shouldContainAll
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import org.hamcrest.Matchers.contains
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.put
import org.springframework.test.web.servlet.request.RequestPostProcessor
import tools.jackson.databind.json.JsonMapper
import java.time.Instant
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.UUID

/** Internal QC (ADR-083): materials, the lab's own targets, rules, runs, violations and charts. Invented lots and numbers. */
@IntegrationTest
internal class QcApiTest
    @Autowired
    constructor(
        private val mvc: MockMvc,
        private val labs: TestLabs,
        private val devices: TestDevices,
        private val instruments: TestInstruments,
        private val results: TestResults,
        private val quality: TestQuality,
        private val json: JsonMapper,
    ) {
        @Test
        @Verifies("REQ-QUAL-001")
        fun `a control material has a lot, a level and an expiry, and takes no target once retired`() {
            val lab = setUp()
            val level = quality.material(lab.signatory, 1)
            add(lab.signatory, mapOf("name" to " ", "lot" to "L", "level" to 1, "expiresOn" to LocalDate.now().minusDays(1))).andExpect {
                status { isBadRequest() }
                jsonPath("$.code") { value("QUALITY_MATERIAL_INVALID") }
                jsonPath("$.errors[*].field") { value(contains("name", "expiresOn")) }
            }
            val later = LocalDate.now().plusDays(30)
            add(lab.signatory, mapOf("name" to "Haematology control", "lot" to "LOT-1", "level" to 1, "expiresOn" to later))
                .andExpect { jsonPath("$.code") { value("QUALITY_MATERIAL_EXISTS") } }
            add(lab.bench, mapOf("name" to "Other", "lot" to "X", "level" to 1, "expiresOn" to later)).andExpect {
                status { isForbidden() }
            }

            retire(lab.signatory, level, version = 2).andExpect { status { isPreconditionFailed() } }
            retire(lab.signatory, level, version = 1).andExpect {
                status { isOk() }
                jsonPath("$.retired") { value(true) }
            }
            mvc.get(MATERIALS) { with(lab.bench) }.andExpect { jsonPath("$.items.length()") { value(0) } }
            mvc.get("$MATERIALS?includeRetired=true") { with(lab.bench) }.andExpect { jsonPath("$.items[0].lot") { value("LOT-1") } }
            quality.target(lab.signatory, lab.analyzer, lab.cbc, level, mean = "10", sd = "0.2").andExpect {
                status { isUnprocessableContent() }
                jsonPath("$.code") { value("QUALITY_MATERIAL_UNUSABLE") }
            }
            labs.audited(lab.tenant, "quality") shouldContainAll listOf("quality.qc-material.added", "quality.qc-material.retired")
        }

        @Test
        @Verifies("REQ-QUAL-017")
        fun `the lab warns of results without QC over a day until the signatory or quality manager chooses otherwise`() {
            val lab = setUp()
            mvc.get(REQUIREMENT) { with(lab.bench) }.andExpect {
                jsonPath("$.whenMissing") { value("warn") }
                jsonPath("$.withinHours") { value(24) }
            }
            quality.require(lab.bench, "hold").andExpect { status { isForbidden() } }
            listOf(0, 169).forEach { hours ->
                quality.require(lab.signatory, "hold", hours).andExpect { jsonPath("$.code") { value("QUALITY_REQUIREMENT_INVALID") } }
            }
            repeat(2) { quality.require(lab.signatory, "hold", 12).andExpect { status { isOk() } } }
            quality.require(lab.signatory, "ignore", 12).andExpect { jsonPath("$.whenMissing") { value("ignore") } }
            labs.audited(lab.tenant, "quality").filter { it == "quality.qc-requirement.set" } shouldHaveSize 2
        }

        @Test
        @Verifies("REQ-QUAL-002", "REQ-QUAL-004")
        fun `targets are the lab's own for a measured parameter, and a test uses every rejection rule until fewer are chosen`() {
            val lab = setUp()
            val level = quality.material(lab.signatory, 1)
            quality.target(lab.signatory, lab.analyzer, lab.cbc, level, mean = "10.0", sd = "0.20").andExpect {
                status { isCreated() }
                jsonPath("$.unit") { value("g/dL") }
                jsonPath("$.parameterName") { value("Parameter HB") }
                jsonPath("$.analyzer.name") { value("Haematology 1") }
                jsonPath("$.test.code") { value("CBC") }
            }
            quality.target(lab.signatory, lab.analyzer, lab.cbc, level, mean = "10", sd = "0", parameter = "TLC").andExpect {
                status { isBadRequest() }
                jsonPath("$.errors[0].field") { value("sd") }
            }
            quality.target(lab.signatory, lab.analyzer, lab.abo, level, mean = "1", sd = "1", parameter = "ABO").andExpect {
                jsonPath("$.code") { value("QUALITY_NOT_MEASURED") }
            }
            quality.target(lab.bench, lab.analyzer, lab.cbc, level, mean = "10", sd = "1").andExpect { status { isForbidden() } }
            quality.run(lab.bench, lab.analyzer, lab.cbc, QcReading(level, "HB", "10.1")).andExpect { status { isCreated() } }
            quality.target(lab.signatory, lab.analyzer, lab.cbc, level, mean = "10.4", sd = "0.3").andExpect { status { isCreated() } }
            mvc.get("$TARGETS?analyzerId=${lab.analyzer}") { with(lab.bench) }.andExpect {
                jsonPath("$.items[*].mean") { value(contains(10.4)) }
            }
            mvc.get("$RUNS?analyzerId=${lab.analyzer}&testId=${lab.cbc}") { with(lab.bench) }.andExpect {
                jsonPath("$.items[0].readings[0].mean") { value(10.0) }
                jsonPath("$.items[0].readings[0].z") { value(0.5) }
            }

            mvc.get("$RULE_SETS/${lab.cbc}") { with(lab.bench) }.andExpect {
                jsonPath("$.rules") { value(contains("1-3s", "2-2s", "R-4s", "4-1s", "10x")) }
                jsonPath("$.chosen") { value(false) }
            }
            chooseRules(lab.signatory, lab.cbc, "1-2s").andExpect { jsonPath("$.code") { value("QUALITY_RULES_INVALID") } }
            chooseRules(lab.bench, lab.cbc, "1-3s").andExpect { status { isForbidden() } }
            chooseRules(lab.signatory, lab.cbc, "2-2s", "1-3s").andExpect {
                status { isOk() }
                jsonPath("$.rules") { value(contains("1-3s", "2-2s")) }
                jsonPath("$.chosen") { value(true) }
            }
            labs.audited(lab.tenant, "quality") shouldContainAll listOf("quality.qc-target.set", "quality.qc-rule-set.set")
        }

        @Test
        @Verifies("REQ-QUAL-003", "REQ-QUAL-005")
        fun `a rejected run raises a violation, resolved with the corrective action only after a run that passes`() {
            val lab = setUp()
            val (low, high) = targets(lab)
            val earlier = Instant.now().minus(2, ChronoUnit.HOURS)
            quality.run(lab.bench, lab.analyzer, lab.cbc, QcReading(low, "HB", "10.1"), QcReading(high, "HB", "15.0"), runAt = earlier)
                .andExpect { jsonPath("$.status") { value("accepted") } }
            quality.run(lab.bench, lab.analyzer, lab.cbc, QcReading(low, "HB", "10.5"), runAt = earlier.plusSeconds(60)).andExpect {
                jsonPath("$.status") { value("warning") }
                jsonPath("$.readings[0].rules") { value(contains("1-2s")) }
            }
            val rejected =
                quality.run(
                    lab.bench,
                    lab.analyzer,
                    lab.cbc,
                    QcReading(low, "HB", "10.7"),
                    QcReading(high, "HB", "14.8"),
                    runAt = earlier.plusSeconds(120),
                )
                    .andExpect {
                        jsonPath("$.status") { value("rejected") }
                        jsonPath("$.readings[0].rules") { value(contains("1-2s", "1-3s", "2-2s")) }
                        jsonPath("$.readings[1].rules.length()") { value(0) }
                    }.andReturn()
            val violation = UUID.fromString(JsonPath.read(rejected.response.contentAsString, "$.violationId"))
            mvc.get(VIOLATIONS) { with(lab.bench) }.andExpect {
                jsonPath("$.items[0].id") { value(violation.toString()) }
                jsonPath("$.items[0].rules") { value(contains("1-3s", "2-2s")) }
                jsonPath("$.items[0].run.status") { value("rejected") }
            }

            quality.resolve(lab.signatory, violation).andExpect { jsonPath("$.code") { value("QUALITY_PASSING_RUN_MISSING") } }
            quality.resolve(lab.bench, violation).andExpect { status { isForbidden() } }
            quality.run(lab.bench, lab.analyzer, lab.cbc, QcReading(high, "HB", "15.0")).andExpect {
                jsonPath("$.status") { value("accepted") }
            }
            quality.resolve(lab.signatory, violation).andExpect { jsonPath("$.code") { value("QUALITY_PASSING_RUN_MISSING") } }
            val passed =
                quality.run(lab.bench, lab.analyzer, lab.cbc, QcReading(low, "HB", "10.0"), QcReading(high, "HB", "15.1")).andReturn()
            quality.resolve(lab.signatory, violation).andExpect {
                status { isOk() }
                jsonPath("$.correctiveAction") { value(TestQuality.CORRECTIVE_ACTION) }
                jsonPath("$.resolvingRunId") { value(JsonPath.read<String>(passed.response.contentAsString, "$.id")) }
            }
            quality.resolve(lab.signatory, violation, version = 2).andExpect { jsonPath("$.code") { value("QUALITY_VIOLATION_RESOLVED") } }
            mvc.get(VIOLATIONS) { with(lab.bench) }.andExpect { jsonPath("$.items.length()") { value(0) } }
            mvc.get("$VIOLATIONS?status=resolved") {
                with(lab.bench)
            }.andExpect { jsonPath("$.items[0].id") { value(violation.toString()) } }
            val audited = labs.audited(lab.tenant, "quality")
            audited shouldContainAll listOf("quality.qc-violation.raised", "quality.qc-violation.resolved")
            audited.count { it == "quality.qc-run.recorded" } shouldBe 5
        }

        @Test
        @Verifies("REQ-QUAL-006")
        fun `the Levey-Jennings chart shows a material's values against their targets, over at most 93 days`() {
            val lab = setUp()
            val (low, high) = targets(lab)
            val start = Instant.now().minus(1, ChronoUnit.DAYS)
            listOf("10.1", "9.7", "10.5").forEachIndexed { index, value ->
                quality.run(
                    lab.bench,
                    lab.analyzer,
                    lab.cbc,
                    QcReading(low, "HB", value),
                    QcReading(high, "HB", "15"),
                    runAt =
                        start.plusSeconds(index * 60L),
                )
                    .andExpect { status { isCreated() } }
            }
            val chart = "$LEVEY_JENNINGS?analyzerId=${lab.analyzer}&testId=${lab.cbc}&parameterCode=HB&materialId=$low"
            mvc.get(chart) { with(labs.staff(lab.tenant, StandardRole.LAB_ADMIN)) }.andExpect {
                status { isOk() }
                jsonPath("$.points[*].value") { value(contains(10.1, 9.7, 10.5)) }
                jsonPath("$.points[*].z") { value(contains(0.5, -1.5, 2.5)) }
                jsonPath("$.points[2].rules") { value(contains("1-2s")) }
                jsonPath("$.points[0].mean") { value(10.0) }
                jsonPath("$.unit") { value("g/dL") }
                jsonPath("$.material.level") { value(1) }
            }
            mvc.get("$chart&from=2026-01-01&to=2026-06-01") { with(lab.bench) }.andExpect {
                jsonPath("$.code") { value("QUALITY_PERIOD_INVALID") }
            }
            mvc.get(chart) { with(labs.staff(labs.tenants.create(), StandardRole.TECHNOLOGIST)) }.andExpect { status { isNotFound() } }
            mvc.get(chart) { with(labs.staff(lab.tenant, StandardRole.FRONT_DESK)) }.andExpect { status { isForbidden() } }
        }

        /** Two levels with targets for haemoglobin on the analyzer: 10.0 ± 0.2 and 15.0 ± 0.3. */
        private fun targets(lab: QcLab): Pair<UUID, UUID> {
            val low = quality.material(lab.signatory, 1)
            val high = quality.material(lab.signatory, 2)
            quality.target(lab.signatory, lab.analyzer, lab.cbc, low, mean = "10.0", sd = "0.2").andExpect { status { isCreated() } }
            quality.target(lab.signatory, lab.analyzer, lab.cbc, high, mean = "15.0", sd = "0.3").andExpect { status { isCreated() } }
            return low to high
        }

        private fun setUp(): QcLab {
            val lab = results.lab()
            val admin = labs.staff(lab.tenant, StandardRole.LAB_ADMIN)
            val signatory = labs.staff(lab.tenant, StandardRole.SIGNATORY)
            val analyzer = instruments.analyzer(admin, devices.agent(lab.tenant, admin).deviceId)
            instruments.approvedMapping(admin, signatory, analyzer, "HGB", lab.cbc, parameter = "HB")
            return QcLab(lab.tenant, analyzer, lab.cbc, lab.abo, lab.bench, signatory)
        }

        private fun add(
            staff: RequestPostProcessor,
            body: Map<String, Any>,
        ) = mvc.post(MATERIALS) {
            with(staff)
            with(csrfToken())
            header("Idempotency-Key", UUID.randomUUID())
            contentType = MediaType.APPLICATION_JSON
            content = json.writeValueAsString(body)
        }

        private fun retire(
            staff: RequestPostProcessor,
            material: UUID,
            version: Int,
        ) = mvc.post("$MATERIALS/$material/retirement") {
            with(staff)
            with(csrfToken())
            header("If-Match", "\"$version\"")
        }

        private fun chooseRules(
            staff: RequestPostProcessor,
            test: UUID,
            vararg rules: String,
        ) = mvc.put("$RULE_SETS/$test") {
            with(staff)
            with(csrfToken())
            contentType = MediaType.APPLICATION_JSON
            content = json.writeValueAsString(mapOf("rules" to rules.toList()))
        }

        private data class QcLab(
            val tenant: TestTenant,
            val analyzer: UUID,
            val cbc: UUID,
            val abo: UUID,
            val bench: RequestPostProcessor,
            val signatory: RequestPostProcessor,
        )
    }

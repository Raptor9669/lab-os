package com.labos.quality.internal.web

import com.jayway.jsonpath.JsonPath
import com.labos.astm.ResultLine
import com.labos.platform.StandardRole
import com.labos.test.IntegrationTest
import com.labos.test.TestDevices
import com.labos.test.TestInstruments
import com.labos.test.TestLabs
import com.labos.test.TestQuality
import com.labos.test.TestQuality.Companion.CONTROL_IDS
import com.labos.test.TestQuality.Companion.READINGS
import com.labos.test.TestQuality.Companion.RUNS
import com.labos.test.TestQuality.Companion.VIOLATIONS
import com.labos.test.TestResults
import com.labos.test.TestTenant
import com.labos.test.csrfToken
import com.labos.testkit.Verifies
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.awaitility.Awaitility.await
import org.hamcrest.Matchers.contains
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.request.RequestPostProcessor
import tools.jackson.databind.json.JsonMapper
import java.time.Duration
import java.time.Instant
import java.util.UUID

/** QC values read from analyzers' own messages (ADR-123). Invented lots and numbers. */
@IntegrationTest
internal class QcReadingApiTest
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
        @Verifies("REQ-QUAL-013")
        fun `a live analyzer's control values are recorded as a run, by the sample IDs the lab set up`() {
            val lab = setUp()
            val sentBefore = Instant.now()
            send(lab, sentBefore, qc(1, "QC-L1", "HGB", "10.1"))
            instruments.approveInterface(lab.signatory, lab.analyzer)

            send(lab, Instant.now(), qc(1, "QC-L1", "HGB", "10.1"), qc(2, "QC-L2", "HGB", "15.2"))
            val runs = awaitRuns(lab, 1)
            JsonPath.read<Boolean>(runs, "$.items[0].fromAnalyzer") shouldBe true
            JsonPath.read<String>(runs, "$.items[0].status") shouldBe "accepted"
            JsonPath.read<List<Double>>(runs, "$.items[0].readings[*].value") shouldContainExactly listOf(10.1, 15.2)
            // What came before the interface was validated isn't QC.
            mvc.get(READINGS) { with(lab.bench) }.andExpect { jsonPath("$.items.length()") { value(0) } }
            labs.audited(lab.tenant, "quality") shouldContain "quality.qc-control-id.set"
        }

        @Test
        @Verifies("REQ-QUAL-013", "REQ-QUAL-005")
        fun `levels the analyzer sends apart are checked together, and reject and resolve as one run`() {
            val lab = setUp()
            instruments.approveInterface(lab.signatory, lab.analyzer)
            val start = Instant.now()
            // Both levels are a little over 2 SD high: each alone only warns, together they fail 2-2s.
            send(lab, start, qc(1, "QC-L1", "HGB", "10.5"))
            awaitRuns(lab, 1)
            send(lab, start.plusSeconds(180), qc(1, "QC-L2", "HGB", "15.7"))
            JsonPath.read<List<String>>(awaitRuns(lab, 2), "$.items[*].status") shouldContainExactly listOf("rejected", "warning")
            val violations = mvc.get(VIOLATIONS) { with(lab.bench) }.andReturn().response.contentAsString
            JsonPath.read<List<String>>(violations, "$.items[0].rules") shouldContainExactly listOf("2-2s")
            val violation = UUID.fromString(JsonPath.read(violations, "$.items[0].id"))

            send(lab, start.plusSeconds(1200), qc(1, "QC-L1", "HGB", "10.0"))
            awaitRuns(lab, 3)
            quality.resolve(lab.signatory, violation).andExpect { jsonPath("$.code") { value("QUALITY_PASSING_RUN_MISSING") } }
            send(lab, start.plusSeconds(1260), qc(1, "QC-L2", "HGB", "15.0"))
            awaitRuns(lab, 4)
            quality.resolve(lab.signatory, violation).andExpect { status { isOk() } }
        }

        @Test
        @Verifies("REQ-QUAL-014")
        fun `a value that can't be recorded waits with what it needs, until it is set up or dismissed with a reason`() {
            val lab = setUp()
            instruments.approveInterface(lab.signatory, lab.analyzer)
            send(lab, Instant.now(), qc(1, "QC-NEW", "HGB", "10.1"), qc(2, "QC-L1", "PLT", "220"), qc(3, "QC-L1", "HGB", "----"))
            val waiting = awaitWaiting(lab, 3)
            JsonPath.read<List<String>>(waiting, "$.items[*].waitingFor") shouldContainExactly listOf("control", "mapping", "number")

            setControl(lab.bench, lab, "QC-NEW", lab.low).andExpect { status { isForbidden() } }
            setControl(lab.signatory, lab, "QC\u0007", lab.low).andExpect { jsonPath("$.code") { value("QUALITY_CONTROL_ID_INVALID") } }
            setControl(lab.signatory, lab, "QC-NEW", lab.low).andExpect {
                status { isOk() }
                jsonPath("$.items[*].sampleId") { value(contains("QC-L1", "QC-L2", "QC-NEW")) }
            }
            readAgain(lab.bench, lab).andExpect {
                jsonPath("$.recorded") { value(1) }
                jsonPath("$.waiting") { value(2) }
            }
            readAgain(lab.bench, lab).andExpect { jsonPath("$.recorded") { value(0) } }
            JsonPath.read<List<Any>>(awaitRuns(lab, 1), "$.items").size shouldBe 1

            val dash = JsonPath.read<List<String>>(waiting, "$.items[?(@.waitingFor == 'number')].id").single()
            dismiss(lab.bench, dash, " ").andExpect { jsonPath("$.code") { value("QUALITY_DISMISSAL_INVALID") } }
            dismiss(lab.bench, dash, "The probe was blocked").andExpect {
                status { isOk() }
                jsonPath("$.status") { value("dismissed") }
            }
            dismiss(lab.bench, dash, "Again").andExpect { jsonPath("$.code") { value("QUALITY_READING_RESOLVED") } }
            mvc.get(READINGS) { with(lab.bench) }.andExpect { jsonPath("$.items[*].waitingFor") { value(contains("mapping")) } }

            setControl(lab.signatory, lab, "QC-NEW", null).andExpect {
                jsonPath("$.items[*].sampleId") { value(contains("QC-L1", "QC-L2")) }
            }
            labs.audited(lab.tenant, "quality") shouldContain "quality.qc-reading.dismissed"
        }

        private fun awaitRuns(
            lab: Lab,
            count: Int,
        ): String = await(lab, "$RUNS?analyzerId=${lab.analyzer}&testId=${lab.cbc}", count)

        private fun awaitWaiting(
            lab: Lab,
            count: Int,
        ): String = await(lab, READINGS, count)

        private fun await(
            lab: Lab,
            path: String,
            count: Int,
        ): String =
            await().atMost(WAIT).until(
                { mvc.get(path) { with(lab.bench) }.andReturn().response.contentAsString },
                { JsonPath.read<List<Any>>(it, "$.items").size == count },
            )

        private fun send(
            lab: Lab,
            at: Instant,
            vararg lines: ResultLine,
        ) = instruments.receive(lab.tenant, lab.device, lab.analyzer, at, *lines)

        private fun qc(
            record: Int,
            control: String,
            code: String,
            value: String,
        ) = ResultLine(record, control, code, value, "g/dL", "", "N", "F", "20261222083000", "", qc = true)

        private fun setControl(
            staff: RequestPostProcessor,
            lab: Lab,
            sampleId: String,
            material: UUID?,
        ): ResultActionsDsl = quality.control(staff, lab.analyzer, sampleId, material)

        private fun readAgain(
            staff: RequestPostProcessor,
            lab: Lab,
        ) = post(staff, "$READINGS/rereading", mapOf("analyzerId" to lab.analyzer))

        private fun dismiss(
            staff: RequestPostProcessor,
            reading: String,
            reason: String,
        ) = post(staff, "$READINGS/$reading/dismissal", mapOf("reason" to reason))

        private fun post(
            staff: RequestPostProcessor,
            path: String,
            body: Map<String, Any>,
        ): ResultActionsDsl =
            mvc.post(path) {
                with(staff)
                with(csrfToken())
                contentType = MediaType.APPLICATION_JSON
                content = json.writeValueAsString(body)
            }

        /** An analyzer in validation, with targets of 10.0 ± 0.2 and 15.0 ± 0.3 for the controls it calls QC-L1 and QC-L2. */
        private fun setUp(): Lab {
            val lab = results.lab()
            val admin = labs.staff(lab.tenant, StandardRole.LAB_ADMIN)
            val signatory = labs.staff(lab.tenant, StandardRole.SIGNATORY)
            val device = devices.agent(lab.tenant, admin).deviceId
            val analyzer = instruments.analyzer(admin, device)
            instruments.approvedMapping(admin, signatory, analyzer, "HGB", lab.cbc, parameter = "HB")
            val low = quality.material(signatory, 1)
            val high = quality.material(signatory, 2)
            quality.target(signatory, analyzer, lab.cbc, low, mean = "10.0", sd = "0.2").andExpect { status { isCreated() } }
            quality.target(signatory, analyzer, lab.cbc, high, mean = "15.0", sd = "0.3").andExpect { status { isCreated() } }
            quality.control(signatory, analyzer, "QC-L1", low).andExpect { status { isOk() } }
            quality.control(signatory, analyzer, "QC-L2", high).andExpect { status { isOk() } }
            return Lab(lab.tenant, device, analyzer, lab.cbc, lab.bench, signatory, low)
        }

        private class Lab(
            val tenant: TestTenant,
            val device: UUID,
            val analyzer: UUID,
            val cbc: UUID,
            val bench: RequestPostProcessor,
            val signatory: RequestPostProcessor,
            val low: UUID,
        )

        private companion object {
            val WAIT: Duration = Duration.ofSeconds(10)
        }
    }

package com.labos.instruments.internal.web

import com.jayway.jsonpath.JsonPath
import com.labos.astm.ControlText
import com.labos.astm.ResultLine
import com.labos.connect.AnalyzerMessageReceiver
import com.labos.connect.protocol.AnalyzerMessage
import com.labos.connect.protocol.HostQuery
import com.labos.platform.Actor
import com.labos.platform.ActorContext
import com.labos.platform.DeviceId
import com.labos.platform.StandardRole
import com.labos.platform.TenantContext
import com.labos.test.AcceptedTube
import com.labos.test.IntegrationTest
import com.labos.test.ResultsLab
import com.labos.test.TestDevices
import com.labos.test.TestInstruments
import com.labos.test.TestLabs
import com.labos.test.TestResults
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
import org.springframework.transaction.support.TransactionTemplate
import tools.jackson.databind.json.JsonMapper
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID

/** Resolving the unmatched queue (REQ-INST-011, ADR-044). Invented sample IDs, placeholder ranges. */
@IntegrationTest
internal class UnmatchedQueueApiTest
    @Autowired
    constructor(
        private val mvc: MockMvc,
        private val labs: TestLabs,
        private val devices: TestDevices,
        private val instruments: TestInstruments,
        private val results: TestResults,
        private val receiver: AnalyzerMessageReceiver,
        private val transactions: TransactionTemplate,
        private val json: JsonMapper,
    ) {
        @Test
        @Verifies("REQ-INST-011", "REQ-INST-008")
        fun `a technologist assigns an unmatched result to its sample, which matches it again`() {
            val queue = queued()
            val (lab, tube, group) = queue

            assign(queue.admin, queue.typo, tube.sampleId).andExpect { status { isForbidden() } }
            assign(lab.bench, queue.typo, "2612150000").andExpect {
                status { isUnprocessableContent() }
                jsonPath("$.code") { value("INSTRUMENTS_SAMPLE_UNKNOWN") }
            }
            assign(lab.bench, queue.typo, group.sampleId).andExpect { jsonPath("$.code") { value("INSTRUMENTS_RESULT_NOT_ORDERED") } }
            assign(lab.bench, queue.unmapped, tube.sampleId).andExpect { jsonPath("$.code") { value("INSTRUMENTS_RESULT_UNMAPPED") } }
            assign(lab.bench, queue.typo, " ${tube.sampleId} ").andExpect {
                status { isOk() }
                jsonPath("$.outcome") { value("received") }
                jsonPath("$.sampleId") { value("TYPO-1") }
                jsonPath("$.value") { value("9.9") }
                jsonPath("$.specimenId") { value(tube.specimenId.toString()) }
                jsonPath("$.parameterCode") { value("HB") }
                jsonPath("$.resolvedAt") { exists() }
            }
            assign(lab.bench, queue.typo, tube.sampleId).andExpect { jsonPath("$.code") { value("INSTRUMENTS_RESULT_RESOLVED") } }

            val cbc = results.await(lab.bench, tube.sampleId, count = 1).getValue("CBC")
            results.awaitDetails(lab.bench, cbc) { JsonPath.read<Int>(it, "$.values") == 1 }.let {
                JsonPath.read<String>(it, "$.results[0].value.value") shouldBe "9.9"
                JsonPath.read<String>(it, "$.results[0].value.flag") shouldBe "low"
            }
            labs.audited(lab.tenant, "instruments.result") shouldContainExactly listOf("instruments.result.assigned")
        }

        @Test
        @Verifies("REQ-INST-011")
        fun `a result that belongs to no patient's sample is dismissed with a reason, and kept`() {
            val queue = queued()
            val lab = queue.lab

            dismiss(lab.bench, queue.calibrator, " ").andExpect {
                status { isBadRequest() }
                jsonPath("$.code") { value("INSTRUMENTS_DISMISSAL_INVALID") }
            }
            dismiss(lab.bench, queue.calibrator, "Calibrator run, not a patient's sample").andExpect {
                status { isOk() }
                jsonPath("$.outcome") { value("dismissed") }
                jsonPath("$.resolutionNote") { value("Calibrator run, not a patient's sample") }
                jsonPath("$.value") { value("14.0") }
            }
            dismiss(lab.bench, queue.calibrator, "Again").andExpect { jsonPath("$.code") { value("INSTRUMENTS_RESULT_RESOLVED") } }
            dismiss(queue.admin, queue.typo, "Not a sample").andExpect { status { isForbidden() } }
            dismiss(labs.staff(labs.tenants.create(), StandardRole.TECHNOLOGIST), queue.unmapped, "Not ours").andExpect {
                status { isNotFound() }
            }

            JsonPath.read<List<String>>(
                mvc.get(UNMATCHED) { with(lab.bench) }.andReturn().response.contentAsString,
                "$.items[*].result.id",
            ) shouldContainExactly listOf(queue.typo, queue.unmapped).map(UUID::toString)
            labs.audited(lab.tenant, "instruments.result") shouldContainExactly listOf("instruments.result.dismissed")
        }

        @Test
        @Verifies("REQ-INST-012")
        fun `results sent during an outage attach by themselves once back-entry registers the sample and it is accepted`() {
            val lab = results.lab()
            val admin = labs.staff(lab.tenant, StandardRole.LAB_ADMIN)
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val signatory = labs.staff(lab.tenant, StandardRole.SIGNATORY)
            val agent = devices.agent(lab.tenant, admin)
            val analyzer = instruments.analyzer(admin, agent.deviceId)
            instruments.approvedMapping(admin, signatory, analyzer, "HGB", lab.cbc, parameter = "HB")
            instruments.approveInterface(signatory, analyzer)
            val block = send(admin, "/api/v1/specimen/downtime-blocks", mapOf("siteId" to lab.tenant.siteId.value, "size" to BLOCK))
            val sampleId = JsonPath.read<String>(block, "$.firstSampleId")

            // During the outage the analyzer sends a haemoglobin, and an unmapped code, for the pre-printed label.
            val message =
                AnalyzerMessage.of(
                    analyzer,
                    Instant.now(),
                    ControlText.read(FRAMES),
                    listOf(result(1, sampleId, "HGB", "13.1"), result(2, sampleId, "XYZ", "1.0")),
                    emptyList(),
                )
            TenantContext.runAs(lab.tenant.tenantId) {
                ActorContext.runAs(Actor.device(DeviceId(agent.deviceId), lab.tenant.siteId)) {
                    transactions.executeWithoutResult { receiver.received(DeviceId(agent.deviceId), UUID.randomUUID(), message) }
                }
            }
            unmatchedSampleIds(lab) shouldContainExactly listOf(sampleId, sampleId)

            val occurredAt = Instant.now().minus(2, ChronoUnit.HOURS)
            val visit =
                labs.visit(desk, labs.patient(desk), lab.tenant.siteId, lab.cbc, backEntry = mapOf("occurredAt" to occurredAt.toString()))
            val specimen = backEnter(desk, visit, sampleId, occurredAt)
            mvc
                .put("/api/v1/specimen/specimens/$specimen/acceptance") {
                    with(lab.bench)
                    with(csrfToken())
                }.andExpect { status { isOk() } }

            val cbc = results.await(lab.bench, sampleId, count = 1).getValue("CBC")
            results.awaitDetails(lab.bench, cbc) { JsonPath.read<Int>(it, "$.values") == 1 }.let {
                JsonPath.read<String>(it, "$.results[0].value.value") shouldBe "13.1"
            }
            // The unmapped code still matches nothing, so it waits for a technologist.
            unmatchedSampleIds(lab) shouldContainExactly listOf(sampleId)
            labs.audited(lab.tenant, "instruments.result") shouldContainExactly listOf("instruments.result.attached")
            mvc.get("/api/v1/instruments/analyzers/$analyzer/messages") { with(admin) }.andExpect {
                status { isOk() }
                jsonPath("$.items[0].results[0].outcome") { value("received") }
                jsonPath("$.items[0].results[0].resolvedAt") { exists() }
                jsonPath("$.items[0].results[1].outcome") { value("unmatched") }
            }
        }

        private fun unmatchedSampleIds(lab: ResultsLab): List<String> =
            JsonPath.read(mvc.get(UNMATCHED) { with(lab.bench) }.andReturn().response.contentAsString, "$.items[*].result.sampleId")

        /** Back-enters [visit]'s one tube as [sampleId], collected and received just after [occurredAt]; the sample's ID. */
        private fun backEnter(
            desk: RequestPostProcessor,
            visit: Any,
            sampleId: String,
            occurredAt: Instant,
        ): String {
            val sample =
                mapOf(
                    "position" to 1,
                    "sampleId" to sampleId,
                    "collectedAt" to occurredAt.plusSeconds(MINUTE).toString(),
                    "receivedAt" to occurredAt.plusSeconds(2 * MINUTE).toString(),
                )
            return JsonPath.read(send(desk, "/api/v1/specimen/back-entries/$visit", mapOf("samples" to listOf(sample))), "$.items[0].id")
        }

        private fun send(
            staff: RequestPostProcessor,
            path: String,
            body: Map<String, Any>,
        ): String =
            mvc
                .post(path) {
                    with(staff)
                    with(csrfToken())
                    header("Idempotency-Key", UUID.randomUUID())
                    contentType = MediaType.APPLICATION_JSON
                    content = json.writeValueAsString(body)
                }.andExpect { status { isCreated() } }
                .andReturn()
                .response.contentAsString

        /**
         * A live analyzer that sent three results nothing matches: a haemoglobin under a mistyped
         * sample ID, a code it has no mapping for, and a calibrator run.
         */
        private fun queued(): Queue {
            val lab = results.lab()
            val admin = labs.staff(lab.tenant, StandardRole.LAB_ADMIN)
            val signatory = labs.staff(lab.tenant, StandardRole.SIGNATORY)
            val agent = devices.agent(lab.tenant, admin)
            val analyzer = instruments.analyzer(admin, agent.deviceId)
            instruments.approvedMapping(admin, signatory, analyzer, "HGB", lab.cbc, parameter = "HB")
            instruments.approveInterface(signatory, analyzer)
            val tube = instruments.acceptedSample(lab.tenant, lab.cbc)
            val group = instruments.acceptedSample(lab.tenant, lab.abo)
            instruments.awaitAccepted(tube)
            instruments.awaitAccepted(group)
            val message =
                AnalyzerMessage.of(
                    analyzer,
                    Instant.now(),
                    ControlText.read(FRAMES),
                    listOf(result(1, "TYPO-1", "HGB", "9.9"), result(2, "TYPO-2", "XYZ", "1.0"), result(3, "CALIBRATOR", "HGB", "14.0")),
                    listOf(HostQuery(1, "TYPO-1", emptyList())),
                )
            TenantContext.runAs(lab.tenant.tenantId) {
                ActorContext.runAs(Actor.device(DeviceId(agent.deviceId), lab.tenant.siteId)) {
                    transactions.executeWithoutResult { receiver.received(DeviceId(agent.deviceId), UUID.randomUUID(), message) }
                }
            }
            val body = mvc.get(UNMATCHED) { with(lab.bench) }.andReturn().response.contentAsString
            val id = { sampleId: String ->
                UUID.fromString(JsonPath.read<List<String>>(body, "$.items[?(@.result.sampleId == '$sampleId')].result.id").single())
            }
            return Queue(lab, tube, group, admin, id("TYPO-1"), id("TYPO-2"), id("CALIBRATOR"))
        }

        private fun assign(
            staff: RequestPostProcessor,
            result: UUID,
            sampleId: String,
        ): ResultActionsDsl = resolve(staff, "$UNMATCHED/$result/assignment", mapOf("sampleId" to sampleId))

        private fun dismiss(
            staff: RequestPostProcessor,
            result: UUID,
            reason: String,
        ): ResultActionsDsl = resolve(staff, "$UNMATCHED/$result/dismissal", mapOf("reason" to reason))

        private fun resolve(
            staff: RequestPostProcessor,
            path: String,
            body: Map<String, String>,
        ): ResultActionsDsl =
            mvc.put(path) {
                with(staff)
                with(csrfToken())
                contentType = MediaType.APPLICATION_JSON
                content = json.writeValueAsString(body)
            }

        private fun result(
            record: Int,
            sampleId: String,
            code: String,
            value: String,
        ): ResultLine = ResultLine(record, sampleId, code, value, "g/dL", "", "N", "F", "20261216093000", "", false)

        private data class Queue(
            val lab: ResultsLab,
            val tube: AcceptedTube,
            val group: AcceptedTube,
            val admin: RequestPostProcessor,
            val typo: UUID,
            val unmapped: UUID,
            val calibrator: UUID,
        )

        private companion object {
            const val UNMATCHED = "/api/v1/instruments/unmatched-results"
            const val BLOCK = 50
            const val MINUTE = 60L
            const val FRAMES = "<ENQ><STX>1H|\\^&|||Synthetic<CR><ETX>3C<CR><LF><EOT>"
        }
    }

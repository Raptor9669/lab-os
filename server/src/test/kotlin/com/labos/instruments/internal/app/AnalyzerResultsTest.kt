package com.labos.instruments.internal.app

import com.jayway.jsonpath.JsonPath
import com.labos.astm.ControlText
import com.labos.astm.ResultLine
import com.labos.connect.AnalyzerMessageReceiver
import com.labos.connect.protocol.Ack
import com.labos.connect.protocol.AnalyzerMessage
import com.labos.connect.protocol.Analyzers
import com.labos.connect.protocol.HostQuery
import com.labos.connect.protocol.OrderCache
import com.labos.connect.protocol.Payload
import com.labos.instruments.InstrumentResultId
import com.labos.instruments.InstrumentResults
import com.labos.instruments.events.InstrumentResultReceived
import com.labos.instruments.events.UnmatchedResultQueued
import com.labos.platform.Actor
import com.labos.platform.ActorContext
import com.labos.platform.DeviceId
import com.labos.platform.StandardRole
import com.labos.platform.TenantContext
import com.labos.test.IntegrationTest
import com.labos.test.TestAgent
import com.labos.test.TestChannel
import com.labos.test.TestDevices
import com.labos.test.TestInstruments
import com.labos.test.TestInstruments.Companion.ANALYZERS
import com.labos.test.TestLabs
import com.labos.test.TestTenant
import com.labos.test.csrfToken
import com.labos.testkit.Verifies
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import org.hamcrest.Matchers.contains
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.test.context.event.ApplicationEvents
import org.springframework.test.context.event.RecordApplicationEvents
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.put
import org.springframework.test.web.servlet.request.RequestPostProcessor
import org.springframework.transaction.support.TransactionTemplate
import java.time.Duration
import java.time.Instant
import java.util.UUID

/**
 * What analyzers are sent and what they send back (ADR-043): accepted samples reach the order
 * cache, every message is kept with its frames, and results reach patients only from a live
 * analyzer, through approved mappings, for ordered tests.
 */
@IntegrationTest
@RecordApplicationEvents
internal class AnalyzerResultsTest
    @Autowired
    constructor(
        private val mvc: MockMvc,
        private val labs: TestLabs,
        private val devices: TestDevices,
        private val instruments: TestInstruments,
        private val receiver: AnalyzerMessageReceiver,
        private val results: InstrumentResults,
        private val transactions: TransactionTemplate,
    ) {
        @Autowired
        private lateinit var events: ApplicationEvents

        @Test
        @Verifies("REQ-INST-007")
        fun `an accepted sample reaches the order cache of each mapped analyzer at its site, and a newly mapped one gets it too`() {
            val lab = setUp()
            lab.agent.connect().use { channel ->
                channel.hello()
                channel.acknowledge<Analyzers>()
                instruments.acceptedSample(lab.tenant, lab.abo)
                val tube = instruments.acceptedSample(lab.tenant, lab.cbc, lab.abo)

                val entry = channel.acknowledge<OrderCache>().entries.single()
                entry.analyzer shouldBe lab.analyzer
                entry.sampleId shouldBe tube.sampleId
                entry.tests shouldContainExactly listOf("HGB")
                Duration.between(Instant.now(), entry.expiresAt).toHours() shouldBe KEPT_HOURS - 1
                channel.messageWithin(QUIET) shouldBe null

                val second = instruments.analyzer(lab.admin, lab.agent.deviceId, name = "Haematology 2")
                channel.acknowledge<Analyzers>().analyzers shouldHaveSize 2
                instruments.approvedMapping(lab.admin, lab.signatory, second, "HB", lab.cbc)
                channel.acknowledge<OrderCache>().entries.map { Triple(it.analyzer, it.sampleId, it.tests) } shouldContainExactly
                    listOf(Triple(second, tube.sampleId, listOf("HB")))
            }
        }

        @Test
        @Verifies("REQ-INST-020")
        fun `a cancelled test or a rejected sample is taken out of the order cache`() {
            val lab = setUp()
            val bench = labs.staff(lab.tenant, StandardRole.TECHNOLOGIST)
            lab.agent.connect().use { channel ->
                channel.hello()
                channel.acknowledge<Analyzers>()
                val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
                val visit = labs.visit(desk, labs.patient(desk), lab.tenant.siteId, lab.cbc)
                val cancelled = instruments.acceptedSampleOf(lab.tenant, visit)
                channel.acknowledge<OrderCache>().entries.single().tests shouldContainExactly listOf("HGB")
                labs.cancelTests(lab.admin, visit)
                channel.acknowledge<OrderCache>().entries.map { it.sampleId to it.tests } shouldContainExactly
                    listOf(cancelled.sampleId to emptyList())

                val rejected = instruments.acceptedSample(lab.tenant, lab.cbc)
                channel.acknowledge<OrderCache>().entries.single().tests shouldContainExactly listOf("HGB")
                mvc
                    .put("/api/v1/specimen/specimens/${rejected.specimenId}/rejection") {
                        with(bench)
                        with(csrfToken())
                        contentType = MediaType.APPLICATION_JSON
                        content = """{"reason":"clotted"}"""
                    }.andExpect { status { isOk() } }
                channel.acknowledge<OrderCache>().entries.map { it.sampleId to it.tests } shouldContainExactly
                    listOf(rejected.sampleId to emptyList())
            }
        }

        @Test
        @Verifies("REQ-INST-008", "REQ-CONN-004")
        fun `a device's analyzer message is stored once with its frames, and one from an analyzer it doesn't reach is refused`() {
            val lab = setUp()
            val tube = instruments.acceptedSample(lab.tenant, lab.cbc)
            instruments.awaitAccepted(tube)
            val other =
                labs.tenants.create().let { stranger ->
                    val admin = labs.staff(stranger, StandardRole.LAB_ADMIN)
                    instruments.analyzer(admin, devices.agent(stranger, admin).deviceId)
                }
            val message =
                message(
                    lab.analyzer,
                    Instant.now(),
                    result(1, tube.sampleId, "HGB", "9.8"),
                    result(2, tube.sampleId, "WBC", "7.50"),
                    result(3, UNKNOWN_SAMPLE, "HGB", "12.1"),
                    result(4, "QC-LEVEL-1", "HGB", "13.0", qc = true),
                )

            lab.agent.connect().use { channel ->
                channel.hello()
                channel.acknowledge<Analyzers>()
                channel.acknowledge<OrderCache>().entries.single().sampleId shouldBe tube.sampleId
                val sent = channel.send(message)
                channel.next<Ack>().second shouldBe Ack.done(sent)
                channel.send(message, id = sent)
                channel.next<Ack>().second shouldBe Ack.done(sent)
                val refused = channel.send(message.copy(analyzer = other))
                channel.next<Ack>().second shouldBe Ack.failed(refused, "The analyzer isn't one this device reaches")
            }

            val bench = labs.staff(lab.tenant, StandardRole.TECHNOLOGIST)
            val stored = mvc.get("$ANALYZERS/${lab.analyzer}/messages") { with(bench) }.andReturn().response.contentAsString
            JsonPath.read<List<Any>>(stored, "$.items") shouldHaveSize 1
            JsonPath.read<String>(stored, "$.items[0].frames") shouldBe FRAMES
            JsonPath.read<List<String>>(stored, "$.items[0].results[*].outcome") shouldContainExactly
                listOf("held", "unmapped", "unmatched", "quality-control")
            JsonPath.read<String>(stored, "$.items[0].results[0].specimenId") shouldBe tube.specimenId.toString()
            JsonPath.read<String>(stored, "$.items[0].results[0].value") shouldBe "9.8"
            JsonPath.read<String>(stored, "$.items[0].queries[0].sampleId") shouldBe tube.sampleId
            mvc.get("/api/v1/instruments/unmatched-results") { with(bench) }.andExpect {
                jsonPath("$.items[*].result.sampleId") { value(contains(UNKNOWN_SAMPLE)) }
                jsonPath("$.items[0].analyzerName") { value("Haematology 1") }
            }
            mvc.get("$ANALYZERS/${lab.analyzer}/messages") { with(labs.staff(lab.tenant, StandardRole.FRONT_DESK)) }.andExpect {
                status { isForbidden() }
            }
            labs.audited(lab.tenant, "instruments.message") shouldContainExactly listOf("instruments.message.stored")
        }

        @Test
        @Verifies("REQ-INST-008", "REQ-INST-009")
        fun `results are held until the interface validation is approved, and only those received after it are announced`() {
            val lab = setUp()
            val tube = instruments.acceptedSample(lab.tenant, lab.cbc)
            instruments.awaitAccepted(tube)
            val beforeApproval = Instant.now()

            receive(
                lab,
                message(lab.analyzer, beforeApproval, result(1, tube.sampleId, "HGB", "9.8"), result(2, UNKNOWN_SAMPLE, "HGB", "12.1")),
            )
            events.stream(InstrumentResultReceived::class.java).toList().shouldBeEmpty()
            val queued = events.stream(UnmatchedResultQueued::class.java).toList().single()
            queued.analyzerId.value shouldBe lab.analyzer
            queued.siteId shouldBe lab.tenant.siteId

            instruments.approveInterface(lab.signatory, lab.analyzer)
            receive(lab, message(lab.analyzer, beforeApproval, result(1, tube.sampleId, "HGB", "9.9")))
            receive(
                lab,
                message(lab.analyzer, Instant.now(), result(1, tube.sampleId, "HGB", "10.1"), result(2, tube.sampleId, "WBC", "7.50")),
            )

            val announced = events.stream(InstrumentResultReceived::class.java).toList().single()
            announced.analyzerId.value shouldBe lab.analyzer
            announced.specimenId.value shouldBe tube.specimenId
            announced.parameterCode shouldBe "HB"
            val result = lab.tenant.asDevice(lab.agent) { results.find(announced.resultId) }
            result shouldNotBe null
            result?.value shouldBe "10.1"
            result?.orderItemId shouldBe announced.orderItemId
            result?.testVersionId shouldBe announced.testVersionId
            val held =
                JsonPath.read<List<String>>(
                    mvc.get("$ANALYZERS/${lab.analyzer}/messages") { with(lab.admin) }.andReturn().response.contentAsString,
                    "$.items[*].results[?(@.outcome == 'held')].id",
                )
            held shouldHaveSize 2
            held.forEach { lab.tenant.asDevice(lab.agent) { results.find(InstrumentResultId(UUID.fromString(it))) } shouldBe null }
        }

        /** A lab with a device, an analyzer on it in validation, and its HGB code mapped to the CBC's HB. */
        private fun setUp(): AnalyzerLab {
            val priced = labs.withPricedTests()
            val admin = labs.staff(priced.tenant, StandardRole.LAB_ADMIN)
            val signatory = labs.staff(priced.tenant, StandardRole.SIGNATORY)
            val agent = devices.agent(priced.tenant, admin)
            val analyzer = instruments.analyzer(admin, agent.deviceId)
            instruments.approvedMapping(admin, signatory, analyzer, "HGB", priced.cbc)
            return AnalyzerLab(priced.tenant, admin, signatory, agent, analyzer, priced.cbc, priced.abo)
        }

        private fun receive(
            lab: AnalyzerLab,
            message: AnalyzerMessage,
        ) {
            lab.tenant.asDevice(lab.agent) {
                transactions.executeWithoutResult { receiver.received(DeviceId(lab.agent.deviceId), UUID.randomUUID(), message) }
            }
        }

        private fun message(
            analyzer: UUID,
            receivedAt: Instant,
            vararg results: ResultLine,
        ): AnalyzerMessage =
            AnalyzerMessage.of(
                analyzer,
                receivedAt,
                ControlText.read(FRAMES),
                results.toList(),
                listOf(HostQuery(2, results.first().sampleId, emptyList())),
            )

        private fun result(
            record: Int,
            sampleId: String,
            code: String,
            value: String,
            qc: Boolean = false,
        ): ResultLine = ResultLine(record, sampleId, code, value, "g/dL", "", "N", "F", "20261215093000", "", qc)

        private inline fun <reified T : Payload> TestChannel.acknowledge(): T {
            val (message, payload) = next<T>()
            send(Ack.done(message.id))
            return payload
        }

        private fun <T> TestTenant.asDevice(
            agent: TestAgent,
            block: () -> T,
        ): T = TenantContext.runAs(tenantId) { ActorContext.runAs(Actor.device(DeviceId(agent.deviceId), siteId), block) }

        private data class AnalyzerLab(
            val tenant: TestTenant,
            val admin: RequestPostProcessor,
            val signatory: RequestPostProcessor,
            val agent: TestAgent,
            val analyzer: UUID,
            val cbc: UUID,
            val abo: UUID,
        )

        private companion object {
            const val UNKNOWN_SAMPLE = "2612159999"
            const val KEPT_HOURS = 72L
            const val FRAMES = "<ENQ><STX>1H|\\^&|||Synthetic<CR><ETX>3C<CR><LF><EOT>"
            val QUIET: Duration = Duration.ofSeconds(1)
        }
    }

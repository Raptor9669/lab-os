package com.labos.instruments.internal.web

import com.jayway.jsonpath.JsonPath
import com.labos.connect.protocol.Ack
import com.labos.connect.protocol.AnalyzerLink
import com.labos.connect.protocol.AnalyzerSetup
import com.labos.connect.protocol.Analyzers
import com.labos.connect.protocol.FlowControl
import com.labos.connect.protocol.LinkMode
import com.labos.connect.protocol.Parity
import com.labos.connect.protocol.SerialSettings
import com.labos.platform.StandardRole
import com.labos.test.IntegrationTest
import com.labos.test.TestChannel
import com.labos.test.TestDevices
import com.labos.test.TestInstruments
import com.labos.test.TestInstruments.Companion.ANALYZERS
import com.labos.test.TestLabs
import com.labos.test.TestTenant
import com.labos.test.csrfToken
import com.labos.testkit.Verifies
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.hamcrest.Matchers.contains
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.MockHttpServletRequestDsl
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.MockMvcResultMatchersDsl
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.put
import org.springframework.test.web.servlet.request.RequestPostProcessor
import tools.jackson.databind.json.JsonMapper
import java.util.UUID

/** The lab's analyzers, their mappings and interface validation, as staff set them up (ADR-043). */
@IntegrationTest
internal class AnalyzerApiTest
    @Autowired
    constructor(
        private val mvc: MockMvc,
        private val labs: TestLabs,
        private val devices: TestDevices,
        private val instruments: TestInstruments,
        private val json: JsonMapper,
    ) {
        @Test
        @Verifies("REQ-INST-005")
        fun `the lab admin adds, changes and retires analyzers, and the device gets the latest each time`() {
            val tenant = labs.tenants.create()
            val admin = labs.staff(tenant, StandardRole.LAB_ADMIN)
            val agent = devices.agent(tenant, admin)

            agent.connect().use { channel ->
                channel.hello()
                val added =
                    add(admin, instruments.settings(agent.deviceId)).andExpect {
                        status { isCreated() }
                        header { string("ETag", "\"1\"") }
                        jsonPath("$.status") { value("validating") }
                        jsonPath("$.siteId") { value(tenant.siteId.value.toString()) }
                        jsonPath("$.liveSince") { doesNotExist() }
                    }.id()
                channel.analyzers().single().let { setup ->
                    setup.id shouldBe added
                    setup.name shouldBe "Haematology 1"
                    setup.link.mode shouldBe LinkMode.CONNECT
                    setup.link.host shouldBe "192.168.1.60"
                    setup.dialect?.code shouldBe "lis02-a2"
                }

                add(admin, instruments.settings(agent.deviceId, name = "Chemistry", mode = "listen", port = LISTEN_PORT))
                    .andExpect { status { isCreated() } }
                channel.analyzers().map { it.name } shouldContainExactly listOf("Chemistry", "Haematology 1")

                change(admin, added, "\"1\"", instruments.settings(agent.deviceId, host = "192.168.1.61")).andExpect {
                    status { isOk() }
                    header { string("ETag", "\"2\"") }
                    jsonPath("$.link.host") { value("192.168.1.61") }
                }
                channel.analyzers().first { it.id == added }.link.host shouldBe "192.168.1.61"
                change(admin, added, "\"1\"", instruments.settings(agent.deviceId)).andExpect { status { isPreconditionFailed() } }

                retire(admin, added, "\"2\"").andExpect {
                    status { isOk() }
                    jsonPath("$.status") { value("retired") }
                }
                channel.analyzers().map { it.name } shouldContainExactly listOf("Chemistry")
                retire(admin, added, "\"3\"").andExpect { jsonPath("$.status") { value("retired") } }
                change(admin, added, "\"3\"", instruments.settings(agent.deviceId)).andExpect { refused("INSTRUMENTS_ANALYZER_RETIRED") }
            }

            mvc.get(ANALYZERS) { with(labs.staff(tenant, StandardRole.TECHNOLOGIST)) }.andExpect {
                jsonPath("$.items[*].name") { value(contains("Chemistry", "Haematology 1")) }
                jsonPath("$.items[1].status") { value("retired") }
            }
            labs.audited(tenant, "instruments.analyzer") shouldContainExactly
                listOf(
                    "instruments.analyzer.added",
                    "instruments.analyzer.added",
                    "instruments.analyzer.changed",
                    "instruments.analyzer.retired",
                )
        }

        @Test
        @Verifies("REQ-INST-005")
        fun `an analyzer needs valid settings, a name and port of its own, and an active device at the admin's site`() {
            val tenant = labs.tenants.create()
            val admin = labs.staff(tenant, StandardRole.LAB_ADMIN)
            val device = devices.agent(tenant, admin).deviceId
            instruments.analyzer(admin, device)
            instruments.analyzer(admin, device, name = "Listener").let { listening ->
                change(admin, listening, "\"1\"", instruments.settings(device, name = "Listener", mode = "listen", port = LISTEN_PORT))
                    .andExpect { status { isOk() } }
            }

            add(admin, instruments.settings(device, name = "haematology 1")).andExpect { refused("INSTRUMENTS_ANALYZER_NAME_TAKEN") }
            add(admin, instruments.settings(device, name = "Other", mode = "listen", port = LISTEN_PORT)).andExpect {
                refused("INSTRUMENTS_LISTEN_PORT_TAKEN")
            }
            listOf("not a host", "999.1.1.1", "192.168.1", "192.168.1.60.5").forEach { host ->
                add(admin, instruments.settings(device, name = "Other", host = host)).andExpect {
                    status { isBadRequest() }
                    jsonPath("$.code") { value("INSTRUMENTS_ANALYZER_INVALID") }
                    jsonPath("$.errors[0].field") { value("host") }
                }
            }
            add(admin, instruments.settings(UUID.randomUUID(), name = "Other")).andExpect { refused("INSTRUMENTS_DEVICE_UNAVAILABLE") }
            val elsewhere = labs.addSite(tenant, "SITE2")
            val remote = devices.agent(tenant, admin, site = elsewhere).deviceId
            add(labs.staff(tenant, StandardRole.LAB_ADMIN, site = tenant.siteId), instruments.settings(remote, name = "Other")).andExpect {
                refused("INSTRUMENTS_DEVICE_UNAVAILABLE")
            }
            add(labs.staff(tenant, StandardRole.TECHNOLOGIST), instruments.settings(device, name = "Other")).andExpect {
                status { isForbidden() }
            }
            add(admin, instruments.settings(device, name = "Other")).andExpect { status { isCreated() } }
        }

        @Test
        @Verifies("REQ-INST-014", "REQ-INST-015")
        fun `an analyzer on a serial port speaking HL7 reaches the device, and the port is its alone`() {
            val tenant = labs.tenants.create()
            val admin = labs.staff(tenant, StandardRole.LAB_ADMIN)
            val agent = devices.agent(tenant, admin)
            val line =
                mapOf(
                    "port" to "com3",
                    "baudRate" to 9600,
                    "dataBits" to 8,
                    "parity" to "even",
                    "stopBits" to 1,
                    "flowControl" to "xon-xoff",
                )

            fun serial(
                name: String,
                change: Map<String, Any> = emptyMap(),
            ) = instruments.settings(agent.deviceId, name = name) +
                mapOf("link" to mapOf("mode" to "serial", "serial" to line + change), "dialect" to "hl7-v2-obr")

            agent.connect().use { channel ->
                channel.hello()
                val added =
                    add(admin, serial("Chemistry")).andExpect {
                        status { isCreated() }
                        jsonPath("$.link.serial.port") { value("COM3") }
                        jsonPath("$.link.serial.parity") { value("even") }
                        jsonPath("$.link.host") { doesNotExist() }
                        jsonPath("$.dialect") { value("hl7-v2-obr") }
                    }.id()
                channel.analyzers().single().let { setup ->
                    setup.link shouldBe
                        AnalyzerLink(LinkMode.SERIAL, serial = SerialSettings("COM3", 9600, 8, Parity.EVEN, 1, FlowControl.XON_XOFF))
                    setup.hl7?.code shouldBe "hl7-v2-obr"
                    setup.dialect shouldBe null
                }

                add(admin, serial("Other")).andExpect { refused("INSTRUMENTS_SERIAL_PORT_TAKEN") }
                add(admin, serial("Other", mapOf("port" to "/dev/sda", "baudRate" to 9601))).andExpect {
                    status { isBadRequest() }
                    jsonPath("$.errors[*].field") { value(contains("serialPort", "baudRate")) }
                }
                add(admin, serial("Other") + ("link" to mapOf("mode" to "serial"))).andExpect {
                    jsonPath("$.errors[0].field") { value("serialPort") }
                }
                add(admin, serial("Other") + ("link" to mapOf("mode" to "connect"))).andExpect {
                    jsonPath("$.errors[*].field") { value(contains("host", "port")) }
                }

                // Moved to a network converter, it leaves the port to another.
                change(admin, added, "\"1\"", instruments.settings(agent.deviceId, name = "Chemistry")).andExpect {
                    status { isOk() }
                    jsonPath("$.link.serial") { doesNotExist() }
                }
                add(admin, serial("Other")).andExpect { status { isCreated() } }
            }
        }

        @Test
        @Verifies("REQ-INST-017")
        fun `an analyzer that asks for its tests connects to the device, and has a port to be told them on`() {
            val tenant = labs.tenants.create()
            val admin = labs.staff(tenant, StandardRole.LAB_ADMIN)
            val agent = devices.agent(tenant, admin)

            fun asking(
                link: Map<String, Any>,
                dialect: String = "ihe-law",
            ) = instruments.settings(agent.deviceId, name = "Chemistry") + mapOf("link" to link, "dialect" to dialect)
            val network = mapOf("mode" to "listen", "host" to "192.168.1.60", "port" to LISTEN_PORT)

            add(admin, asking(network + ("mode" to "connect"))).andExpect {
                status { isBadRequest() }
                jsonPath("$.errors[*].field") { value(contains("mode", "ordersPort")) }
            }
            add(admin, asking(network + ("ordersPort" to 6000), dialect = "hl7-v2-spm")).andExpect {
                jsonPath("$.errors[*].field") { value(contains("ordersPort")) }
            }
            agent.connect().use { channel ->
                channel.hello()
                add(admin, asking(network + ("ordersPort" to 6000))).andExpect {
                    status { isCreated() }
                    jsonPath("$.link.ordersPort") { value(6000) }
                    jsonPath("$.dialect") { value("ihe-law") }
                }
                channel.analyzers().single().link shouldBe
                    AnalyzerLink(LinkMode.LISTEN, "192.168.1.60", LISTEN_PORT, ordersPort = 6000)
            }
        }

        @Test
        @Verifies("REQ-INST-005")
        fun `the plan sets how many analyzers a lab has in use, and Comply has none`() {
            val solo = labs.tenants.create(plan = "solo")
            val admin = labs.staff(solo, StandardRole.LAB_ADMIN)
            val device = devices.agent(solo, admin).deviceId
            val first = instruments.analyzer(admin, device)

            add(admin, instruments.settings(device, name = "Second")).andExpect { refused("PLATFORM_PLAN_LIMIT_REACHED") }
            retire(admin, first, "\"1\"").andExpect { status { isOk() } }
            add(admin, instruments.settings(device, name = "Second")).andExpect { status { isCreated() } }

            val comply = labs.tenants.create(plan = "comply")
            add(labs.staff(comply, StandardRole.LAB_ADMIN), instruments.settings(UUID.randomUUID())).andExpect {
                status { isForbidden() }
                jsonPath("$.code") { value("PLATFORM_FEATURE_NOT_INCLUDED") }
            }
        }

        @Test
        @Verifies("REQ-INST-006", "REQ-INST-016")
        fun `the lab admin maps a code to a parameter of an orderable test, and only a signatory approves it`() {
            val (tenant, admin, analyzer) = analyzerLab()
            val signatory = labs.staff(tenant, StandardRole.SIGNATORY)
            val cbc = labs.catalog.orderable(tenant, "CBC", "Complete blood count")
            val draft = labs.catalog.draft(tenant, "ESR")

            val mapping =
                draftMapping(admin, analyzer, "HGB", cbc, unitWhenNone = "g/dL").andExpect {
                    status { isCreated() }
                    header { string("ETag", "\"1\"") }
                    jsonPath("$.status") { value("draft") }
                    jsonPath("$.parameterCode") { value("HB") }
                    jsonPath("$.unitWhenNone") { value("g/dL") }
                }.id()
            draftMapping(admin, analyzer, "HGB", cbc).andExpect { refused("INSTRUMENTS_MAPPING_CODE_TAKEN") }
            draftMapping(admin, analyzer, "WBC", cbc, parameter = "WBC").andExpect { invalidMapping("parameterCode") }
            draftMapping(admin, analyzer, "WBC", draft).andExpect { invalidMapping("testId") }
            draftMapping(admin, analyzer, "WBC", cbc, unitWhenNone = "g/L").andExpect { invalidMapping("unitWhenNone") }
            draftMapping(admin, analyzer, "W|BC", cbc).andExpect { invalidMapping("code") }
            draftMapping(admin, UUID.randomUUID(), "WBC", cbc).andExpect { status { isNotFound() } }

            mappingAction(admin, mapping, "approval", "\"1\"").andExpect { status { isForbidden() } }
            mappingAction(labs.staff(tenant, StandardRole.TECHNOLOGIST), mapping, "approval", "\"1\"").andExpect {
                status { isForbidden() }
            }
            mappingAction(signatory, mapping, "approval", "\"1\"").andExpect {
                status { isOk() }
                header { string("ETag", "\"2\"") }
                jsonPath("$.status") { value("approved") }
                jsonPath("$.approvedAt") { exists() }
            }
            mappingAction(signatory, mapping, "approval", "\"2\"").andExpect { jsonPath("$.status") { value("approved") } }
            mappingAction(admin, mapping, "retirement", "\"1\"").andExpect { status { isPreconditionFailed() } }
            mappingAction(admin, mapping, "retirement", "\"2\"").andExpect { jsonPath("$.status") { value("retired") } }
            mappingAction(signatory, mapping, "approval", "\"3\"").andExpect { refused("INSTRUMENTS_MAPPING_RETIRED") }
            draftMapping(admin, analyzer, "HGB", cbc).andExpect { status { isCreated() } }

            mvc.get("$ANALYZERS/$analyzer") { with(labs.staff(tenant, StandardRole.QUALITY_MANAGER)) }.andExpect {
                header { string("ETag", "\"1\"") }
                jsonPath("$.mappings[*].status") { value(contains("draft", "retired")) }
            }
            labs.audited(tenant, "instruments.mapping") shouldContainExactly
                listOf(
                    "instruments.mapping.drafted",
                    "instruments.mapping.approved",
                    "instruments.mapping.retired",
                    "instruments.mapping.drafted",
                )
        }

        @Test
        @Verifies("REQ-INST-009")
        fun `a signatory approves the interface validation of an analyzer with approved mappings, with its evidence`() {
            val (tenant, admin, analyzer) = analyzerLab()
            val signatory = labs.staff(tenant, StandardRole.SIGNATORY)

            validate(signatory, analyzer, "\"1\"", EVIDENCE).andExpect { refused("INSTRUMENTS_ANALYZER_UNMAPPED") }
            instruments.approvedMapping(admin, signatory, analyzer, "HGB", labs.catalog.orderable(tenant, "CBC"))
            validate(admin, analyzer, "\"1\"", EVIDENCE).andExpect { status { isForbidden() } }
            validate(signatory, analyzer, "\"1\"", "   ").andExpect {
                status { isBadRequest() }
                jsonPath("$.code") { value("INSTRUMENTS_VALIDATION_INVALID") }
            }
            validate(signatory, analyzer, "\"1\"", EVIDENCE).andExpect {
                status { isOk() }
                header { string("ETag", "\"2\"") }
                jsonPath("$.status") { value("live") }
                jsonPath("$.liveSince") { exists() }
            }
            validate(signatory, analyzer, "\"2\"", EVIDENCE).andExpect { jsonPath("$.status") { value("live") } }
            labs.audited(tenant, "instruments.analyzer") shouldContainExactly
                listOf("instruments.analyzer.added", "instruments.analyzer.interface-approved")
        }

        private fun analyzerLab(): Triple<TestTenant, RequestPostProcessor, UUID> {
            val tenant = labs.tenants.create()
            val admin = labs.staff(tenant, StandardRole.LAB_ADMIN)
            return Triple(tenant, admin, instruments.analyzer(admin, devices.agent(tenant, admin).deviceId))
        }

        /** The analyzers the device is sent next, acknowledged as set up. */
        private fun TestChannel.analyzers(): List<AnalyzerSetup> {
            val (message, analyzers) = next<Analyzers>()
            send(Ack.done(message.id))
            return analyzers.analyzers
        }

        private fun add(
            staff: RequestPostProcessor,
            settings: Map<String, Any>,
        ): ResultActionsDsl = mvc.post(ANALYZERS) { send(staff, settings, idempotent = true) }

        private fun change(
            staff: RequestPostProcessor,
            analyzer: UUID,
            ifMatch: String,
            settings: Map<String, Any>,
        ): ResultActionsDsl =
            mvc.put("$ANALYZERS/$analyzer") {
                send(staff, settings)
                header("If-Match", ifMatch)
            }

        private fun retire(
            staff: RequestPostProcessor,
            analyzer: UUID,
            ifMatch: String,
        ): ResultActionsDsl =
            mvc.put("$ANALYZERS/$analyzer/retirement") {
                with(staff)
                with(csrfToken())
                header("If-Match", ifMatch)
            }

        private fun validate(
            staff: RequestPostProcessor,
            analyzer: UUID,
            ifMatch: String,
            evidence: String,
        ): ResultActionsDsl =
            mvc.put("$ANALYZERS/$analyzer/interface-validation") {
                send(staff, mapOf("evidence" to evidence))
                header("If-Match", ifMatch)
            }

        private fun draftMapping(
            staff: RequestPostProcessor,
            analyzer: UUID,
            code: String,
            test: UUID,
            parameter: String = "HB",
            unitWhenNone: String? = null,
        ): ResultActionsDsl =
            mvc.post("$ANALYZERS/$analyzer/test-mappings") {
                val mapping = mapOf("code" to code, "testId" to test, "parameterCode" to parameter)
                send(staff, mapping + listOfNotNull(unitWhenNone?.let { "unitWhenNone" to it }), idempotent = true)
            }

        private fun mappingAction(
            staff: RequestPostProcessor,
            mapping: UUID,
            action: String,
            ifMatch: String,
        ): ResultActionsDsl =
            mvc.put("/api/v1/instruments/test-mappings/$mapping/$action") {
                with(staff)
                with(csrfToken())
                header("If-Match", ifMatch)
            }

        private fun MockHttpServletRequestDsl.send(
            staff: RequestPostProcessor,
            body: Map<String, Any>,
            idempotent: Boolean = false,
        ) {
            with(staff)
            with(csrfToken())
            if (idempotent) header("Idempotency-Key", UUID.randomUUID())
            contentType = MediaType.APPLICATION_JSON
            content = json.writeValueAsString(body)
        }

        private fun MockMvcResultMatchersDsl.refused(code: String) {
            status { isUnprocessableContent() }
            jsonPath("$.code") { value(code) }
        }

        private fun MockMvcResultMatchersDsl.invalidMapping(field: String) {
            status { isBadRequest() }
            jsonPath("$.code") { value("INSTRUMENTS_MAPPING_INVALID") }
            jsonPath("$.errors[0].field") { value(field) }
        }

        private fun ResultActionsDsl.id(): UUID = UUID.fromString(JsonPath.read(andReturn().response.contentAsString, "$.id"))

        private companion object {
            const val LISTEN_PORT = 5100
            const val EVIDENCE = "Ten samples run on the analyzer matched the values received."
        }
    }

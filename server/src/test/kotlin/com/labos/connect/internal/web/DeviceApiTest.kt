package com.labos.connect.internal.web

import com.jayway.jsonpath.JsonPath
import com.labos.connect.events.DeviceEnrolled
import com.labos.connect.events.DeviceRevoked
import com.labos.connect.protocol.Channel
import com.labos.connect.protocol.EnrolmentResponse
import com.labos.connect.protocol.ProtocolCodec
import com.labos.platform.StandardRole
import com.labos.test.IntegrationTest
import com.labos.test.TestAgent
import com.labos.test.TestDatabase
import com.labos.test.TestDevices
import com.labos.test.TestLabs
import com.labos.test.csrfToken
import com.labos.testkit.Verifies
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldMatch
import io.kotest.matchers.string.shouldStartWith
import org.hamcrest.Matchers.contains
import org.hamcrest.Matchers.containsInAnyOrder
import org.hamcrest.Matchers.empty
import org.hamcrest.Matchers.equalTo
import org.hamcrest.Matchers.everyItem
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.test.context.event.ApplicationEvents
import org.springframework.test.context.event.RecordApplicationEvents
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.MockMvcResultMatchersDsl
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.put
import org.springframework.test.web.servlet.request.RequestPostProcessor
import tools.jackson.databind.json.JsonMapper
import java.time.Duration
import java.time.Instant
import java.util.UUID

/** Enrolling devices with the lab admin's one-time codes, revoking them, and their printers (ADR-042). */
@IntegrationTest
@RecordApplicationEvents
internal class DeviceApiTest
    @Autowired
    constructor(
        private val mvc: MockMvc,
        private val labs: TestLabs,
        private val devices: TestDevices,
        private val json: JsonMapper,
    ) {
        @Autowired
        private lateinit var events: ApplicationEvents

        private val codec = ProtocolCodec()

        @Test
        @Verifies("REQ-CONN-001")
        fun `the lab admin makes a one-time code, and a device enrols with it once`() {
            val tenant = labs.tenants.create()
            val admin = labs.staff(tenant, StandardRole.LAB_ADMIN)
            val key = UUID.randomUUID()

            val made = makeCode(admin, tenant.siteId.value, key)
            made.andExpect {
                status { isCreated() }
                jsonPath("$.lab") { value(tenant.slug) }
                jsonPath("$.deviceName") { value("Front desk PC") }
                jsonPath("$.site.code") { value("MAIN") }
            }
            val code = made.read("$.code")
            code shouldMatch Regex("^[0-9A-Z]{4}-[0-9A-Z]{4}-[0-9A-Z]{4}$")
            val left = Duration.between(Instant.now(), Instant.parse(made.read("$.expiresAt")))
            (left > Duration.ofMinutes(29) && left <= Duration.ofMinutes(30)) shouldBe true
            // The stored response leaves the code out: only the response that made it shows it.
            makeCode(admin, tenant.siteId.value, key).andExpect {
                status { isCreated() }
                jsonPath("$.id") { value(made.read("$.id")) }
                jsonPath("$.code") { doesNotExist() }
            }

            val enrolled =
                codec.read(
                    devices
                        .enrol(tenant.slug, code.lowercase().replace("-", " "))
                        .andExpect { status { isCreated() } }
                        .andReturn()
                        .response.contentAsString,
                    EnrolmentResponse::class.java,
                )
            val chain = TestAgent.certificates(enrolled.certificate)
            chain.size shouldBe 2
            chain.first().subjectX500Principal.name shouldBe "CN=${enrolled.deviceId},OU=${tenant.tenantId},O=Lab OS devices"
            Duration.between(chain.first().notBefore.toInstant(), chain.first().notAfter.toInstant()) shouldBe Duration.ofDays(90)
            enrolled.channelUrl shouldStartWith "wss://localhost:"
            enrolled.channelTrust shouldBe TestAgent.pem(chain.last())
            devices.enrol(tenant.slug, code).andExpect { refused("CONNECT_ENROLMENT_REFUSED") }

            mvc.get(DEVICES) { with(admin) }.andExpect {
                status { isOk() }
                jsonPath("$.items[*].id") { value(contains(enrolled.deviceId.toString())) }
                jsonPath("$.items[0].name") { value("Front desk PC") }
                jsonPath("$.items[0].status") { value("offline") }
                jsonPath("$.items[0].site.code") { value("MAIN") }
                jsonPath("$.items[0].certificateExpiresAt") { exists() }
                jsonPath("$.items[0].lastSeenAt") { doesNotExist() }
                jsonPath("$.items[0].printers") { value(empty<Any>()) }
            }
            labs.audited(tenant, "connect") shouldContainExactly listOf("connect.enrolment-code.created", "connect.device.enrolled")
            events.stream(DeviceEnrolled::class.java).filter { it.tenantId == tenant.tenantId }.map { it.deviceId.value }.toList() shouldBe
                listOf(enrolled.deviceId)
        }

        @Test
        @Verifies("REQ-CONN-001")
        fun `an unknown, expired or used code, or a lab that isn't active, is refused the same way`() {
            val tenant = labs.tenants.create()
            val admin = labs.staff(tenant, StandardRole.LAB_ADMIN)
            devices.enrol(tenant.slug, "7KQM-3XPD-W9TA").andExpect { refused("CONNECT_ENROLMENT_REFUSED") }
            devices.enrol(tenant.slug, "not a code").andExpect { refused("CONNECT_ENROLMENT_REFUSED") }
            devices.enrol("no-such-lab", devices.enrolmentCode(admin, tenant.siteId)).andExpect { refused("CONNECT_ENROLMENT_REFUSED") }

            val expired = devices.enrolmentCode(admin, tenant.siteId)
            TestDatabase.executeAsOwner(
                """
                update connect.enrolment_code
                set created_at = created_at - interval '1 hour', expires_at = expires_at - interval '1 hour'
                where tenant_id = '${tenant.tenantId}'
                """.trimIndent(),
            )
            devices.enrol(tenant.slug, expired).andExpect { refused("CONNECT_ENROLMENT_REFUSED") }

            val suspended = devices.enrolmentCode(admin, tenant.siteId)
            TestDatabase.executeAsOwner("update platform.tenant set status = 'suspended' where id = '${tenant.tenantId}'")
            devices.enrol(tenant.slug, suspended).andExpect { refused("CONNECT_ENROLMENT_REFUSED") }
            TestDatabase.executeAsOwner("update platform.tenant set status = 'active' where id = '${tenant.tenantId}'")
            devices.enrol(tenant.slug, suspended).andExpect { status { isCreated() } }
        }

        @Test
        @Verifies("REQ-CONN-001")
        fun `enrolment attempts are limited for each lab, and a request that isn't one is refused`() {
            val tenant = labs.tenants.create()
            repeat(ATTEMPTS) { devices.enrol(tenant.slug, "0000-0000-0000").andExpect { refused("CONNECT_ENROLMENT_REFUSED") } }
            devices.enrol(tenant.slug, "0000-0000-0000").andExpect { status { isTooManyRequests() } }

            val other = labs.tenants.create()
            mvc
                .post(Channel.ENROLMENT_PATH) {
                    contentType = MediaType.APPLICATION_JSON
                    content = """{"lab":"${other.slug}"}"""
                }.andExpect {
                    status { isBadRequest() }
                    jsonPath("$.code") { value("CONNECT_ENROLMENT_INVALID") }
                }
            mvc
                .post(Channel.ENROLMENT_PATH) {
                    contentType = MediaType.APPLICATION_JSON
                    content =
                        json.writeValueAsString(
                            mapOf("lab" to other.slug, "code" to "0000-0000-0000", "csr" to "-----BEGIN CERTIFICATE REQUEST-----\nAAAA\n"),
                        )
                }.andExpect {
                    status { isBadRequest() }
                    jsonPath("$.code") { value("CONNECT_CERTIFICATE_REQUEST_INVALID") }
                }
        }

        @Test
        @Verifies("REQ-CONN-001")
        fun `only the lab admin enrols devices, at the sites they administer and only at open ones`() {
            val tenant = labs.tenants.create()
            val desk = labs.staff(tenant, StandardRole.FRONT_DESK)
            makeCode(desk, tenant.siteId.value).andExpect { status { isForbidden() } }

            val kothrud = labs.addSite(tenant, "KOTH")
            val mainAdmin = labs.staff(tenant, StandardRole.LAB_ADMIN, site = tenant.siteId)
            makeCode(mainAdmin, kothrud.value).andExpect { status { isNotFound() } }

            TestDatabase.executeAsOwner("update platform.site set status = 'closed' where id = '${kothrud.value}'")
            makeCode(labs.staff(tenant, StandardRole.LAB_ADMIN), kothrud.value).andExpect { refused("CONNECT_SITE_CLOSED") }
        }

        @Test
        @Verifies("REQ-CONN-002")
        fun `revoking a device is audited and refuses it printers from then on`() {
            val tenant = labs.tenants.create()
            val admin = labs.staff(tenant, StandardRole.LAB_ADMIN)
            val agent = devices.agent(tenant, admin)
            devices.printer(admin, agent.deviceId)

            mvc.put("$DEVICES/${agent.deviceId}/revocation") { sendAs(admin) }.andExpect {
                status { isOk() }
                jsonPath("$.status") { value("revoked") }
                jsonPath("$.revokedAt") { exists() }
            }
            mvc.put("$DEVICES/${agent.deviceId}/revocation") { sendAs(admin) }.andExpect { status { isOk() } }
            addPrinter(admin, agent.deviceId, "Another printer").andExpect { refused("CONNECT_DEVICE_REVOKED") }
            mvc.get("$PRINTERS?siteId=${tenant.siteId.value}") { with(admin) }.andExpect { jsonPath("$.items") { value(empty<Any>()) } }

            mvc.put("$DEVICES/${agent.deviceId}/revocation") { sendAs(labs.staff(tenant, StandardRole.FRONT_DESK)) }.andExpect {
                status { isForbidden() }
            }
            mvc.put("$DEVICES/${UUID.randomUUID()}/revocation") { sendAs(admin) }.andExpect { status { isNotFound() } }
            labs.audited(tenant, "connect").filter { it == "connect.device.revoked" } shouldBe listOf("connect.device.revoked")
            events.stream(DeviceRevoked::class.java).filter { it.tenantId == tenant.tenantId }.count() shouldBe 1
        }

        @Test
        @Verifies("REQ-SPEC-005")
        fun `the lab admin adds each device's printers, which staff at the site see, and removes them`() {
            val tenant = labs.tenants.create()
            val admin = labs.staff(tenant, StandardRole.LAB_ADMIN)
            val agent = devices.agent(tenant, admin)
            val key = UUID.randomUUID()

            val added = addPrinter(admin, agent.deviceId, "Desk label printer", key)
            added.andExpect {
                status { isCreated() }
                jsonPath("$.deviceId") { value(agent.deviceId.toString()) }
                jsonPath("$.language") { value("zpl") }
                jsonPath("$.host") { value("192.168.1.50") }
                jsonPath("$.port") { value(9100) }
                jsonPath("$.status") { value("active") }
                jsonPath("$.online") { value(false) }
            }
            val printer = added.read("$.id")
            addPrinter(admin, agent.deviceId, "Desk label printer", key).andExpect { jsonPath("$.id") { value(printer) } }
            addPrinter(admin, agent.deviceId, "DESK LABEL PRINTER").andExpect { refused("CONNECT_PRINTER_NAME_TAKEN") }
            addPrinter(admin, agent.deviceId, "Bad host", host = "printer one").andExpect {
                status { isBadRequest() }
                jsonPath("$.errors[0].field") { value("host") }
            }
            addPrinter(labs.staff(tenant, StandardRole.FRONT_DESK), agent.deviceId, "Desk's own").andExpect { status { isForbidden() } }

            val desk = labs.staff(tenant, StandardRole.FRONT_DESK)
            mvc.get("$PRINTERS?siteId=${tenant.siteId.value}") { with(desk) }.andExpect {
                status { isOk() }
                jsonPath("$.items[*].id") { value(contains(printer)) }
            }
            mvc.get("$PRINTERS?siteId=${labs.addSite(tenant, "KOTH").value}") { with(desk) }.andExpect {
                jsonPath("$.items") { value(empty<Any>()) }
            }
            mvc.get(DEVICES) { with(admin) }.andExpect { jsonPath("$.items[0].printers[*].name") { value(contains("Desk label printer")) } }

            mvc.put("$PRINTERS/$printer/removal") { sendAs(admin) }.andExpect {
                status { isOk() }
                jsonPath("$.status") { value("removed") }
            }
            mvc.get("$PRINTERS?siteId=${tenant.siteId.value}") { with(desk) }.andExpect { jsonPath("$.items") { value(empty<Any>()) } }
            addPrinter(admin, agent.deviceId, "Desk label printer").andExpect { status { isCreated() } }
            labs.audited(tenant, "connect.printer") shouldContainExactly
                listOf("connect.printer.added", "connect.printer.removed", "connect.printer.added")
        }

        @Test
        @Verifies("REQ-CONN-010")
        fun `the lab admin adds a report printer by its print queue and tray, and screens choose printers by kind`() {
            val tenant = labs.tenants.create()
            val admin = labs.staff(tenant, StandardRole.LAB_ADMIN)
            val agent = devices.agent(tenant, admin)
            val label = addPrinter(admin, agent.deviceId, "Desk label printer").read("$.id")

            val added =
                addPrinter(
                    admin,
                    agent.deviceId,
                    mapOf(
                        "name" to "Reception laser",
                        "kind" to "report",
                        "queue" to " Reception laser ",
                        "tray" to "Tray 2",
                    ),
                )
            added.andExpect {
                status { isCreated() }
                jsonPath("$.kind") { value("report") }
                jsonPath("$.queue") { value("Reception laser") }
                jsonPath("$.tray") { value("Tray 2") }
                jsonPath("$.language") { doesNotExist() }
                jsonPath("$.host") { doesNotExist() }
            }
            val report = added.read("$.id")
            val backOffice =
                addPrinter(
                    admin,
                    agent.deviceId,
                    mapOf("name" to "Back office", "kind" to "report", "queue" to "Back office", "tray" to " "),
                )
                    .andExpect { jsonPath("$.tray") { doesNotExist() } }
                    .read("$.id")

            addPrinter(admin, agent.deviceId, mapOf("name" to "No queue", "kind" to "report", "host" to "192.168.1.60")).andExpect {
                status { isBadRequest() }
                jsonPath("$.code") { value("CONNECT_PRINTER_INVALID") }
                jsonPath("$.errors[*].field") { value(containsInAnyOrder("queue", "host")) }
                jsonPath("$.errors[*].code") { value(containsInAnyOrder("Required", "Unsupported")) }
            }
            addPrinter(admin, agent.deviceId, mapOf("name" to "Half a label printer", "kind" to "label", "queue" to "Labels")).andExpect {
                status { isBadRequest() }
                jsonPath("$.errors[*].field") { value(containsInAnyOrder("language", "host", "port", "queue")) }
            }
            addPrinter(admin, agent.deviceId, mapOf("name" to "Two lines", "kind" to "report", "queue" to "Reception\nlaser")).andExpect {
                status { isBadRequest() }
                jsonPath("$.errors[0].field") { value("queue") }
                jsonPath("$.errors[0].code") { value("Format") }
            }

            val desk = labs.staff(tenant, StandardRole.FRONT_DESK)
            mvc.get("$PRINTERS?siteId=${tenant.siteId.value}&kind=report") { with(desk) }.andExpect {
                jsonPath("$.items[*].id") { value(contains(backOffice, report)) }
                jsonPath("$.items[*].kind") { value(everyItem(equalTo("report"))) }
            }
            mvc.get("$PRINTERS?siteId=${tenant.siteId.value}&kind=label") { with(desk) }.andExpect {
                jsonPath("$.items[*].id") { value(contains(label)) }
            }
            mvc.get("$PRINTERS?siteId=${tenant.siteId.value}") { with(desk) }.andExpect {
                jsonPath("$.items.length()") { value(3) }
            }
        }

        private fun makeCode(
            staff: RequestPostProcessor,
            site: UUID,
            key: UUID = UUID.randomUUID(),
        ): ResultActionsDsl =
            mvc.post(TestDevices.CODES) {
                sendAs(staff, key)
                content = json.writeValueAsString(mapOf("siteId" to site, "deviceName" to "Front desk PC"))
            }

        private fun addPrinter(
            staff: RequestPostProcessor,
            device: UUID,
            body: Map<String, Any>,
        ): ResultActionsDsl =
            mvc.post("$DEVICES/$device/printers") {
                sendAs(staff)
                content = json.writeValueAsString(body)
            }

        private fun addPrinter(
            staff: RequestPostProcessor,
            device: UUID,
            name: String,
            key: UUID = UUID.randomUUID(),
            host: String = "192.168.1.50",
        ): ResultActionsDsl =
            mvc.post("$DEVICES/$device/printers") {
                sendAs(staff, key)
                content = json.writeValueAsString(mapOf("name" to name, "language" to "zpl", "host" to host, "port" to 9100))
            }

        private fun org.springframework.test.web.servlet.MockHttpServletRequestDsl.sendAs(
            staff: RequestPostProcessor,
            key: UUID = UUID.randomUUID(),
        ) {
            with(staff)
            with(csrfToken())
            header("Idempotency-Key", key)
            contentType = MediaType.APPLICATION_JSON
        }

        private fun MockMvcResultMatchersDsl.refused(code: String) {
            status { isUnprocessableContent() }
            jsonPath("$.code") { value(code) }
        }

        private fun ResultActionsDsl.read(path: String): String = JsonPath.read(andReturn().response.contentAsString, path)

        private companion object {
            const val DEVICES = "/api/v1/connect/devices"
            const val PRINTERS = "/api/v1/connect/printers"
            const val ATTEMPTS = 10
        }
    }

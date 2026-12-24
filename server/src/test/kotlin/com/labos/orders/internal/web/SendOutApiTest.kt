package com.labos.orders.internal.web

import com.jayway.jsonpath.JsonPath
import com.labos.orders.OrderItemId
import com.labos.orders.OrderItems
import com.labos.platform.StandardRole
import com.labos.test.IntegrationTest
import com.labos.test.PricedLab
import com.labos.test.TestLabs
import com.labos.test.TestTenant
import com.labos.test.asSystem
import com.labos.test.csrfToken
import com.labos.testkit.Verifies
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.awaitility.Awaitility.await
import org.hamcrest.Matchers.contains
import org.hamcrest.Matchers.containsInAnyOrder
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.HttpMethod
import org.springframework.http.MediaType
import org.springframework.mock.web.MockMultipartFile
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.multipart
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.put
import org.springframework.test.web.servlet.request.RequestPostProcessor
import org.springframework.transaction.support.TransactionTemplate
import tools.jackson.databind.json.JsonMapper
import java.time.Duration
import java.util.UUID

/** Tests sent to reference labs, and the reports they send back (ADR-066): invented labs and files. */
@IntegrationTest
internal class SendOutApiTest
    @Autowired
    constructor(
        private val mvc: MockMvc,
        private val labs: TestLabs,
        private val json: JsonMapper,
        private val orderItems: OrderItems,
        private val transactions: TransactionTemplate,
    ) {
        @Test
        @Verifies("REQ-ORDR-008")
        fun `the lab admin adds reference labs with a name used once, and retires them, and the bench sees those in use`() {
            val lab = labs.withPricedTests()
            val admin = labs.staff(lab.tenant, StandardRole.LAB_ADMIN)
            val key = UUID.randomUUID()

            val added =
                addLab(admin, "  Invented Reference Laboratory ", city = "Pune", accreditation = "MC-0000", key = key).andExpect {
                    status { isCreated() }
                    jsonPath("$.name") { value("Invented Reference Laboratory") }
                    jsonPath("$.city") { value("Pune") }
                    jsonPath("$.accreditation") { value("MC-0000") }
                    jsonPath("$.retiredAt") { doesNotExist() }
                }.id()
            addLab(admin, "  Invented Reference Laboratory ", city = "Pune", accreditation = "MC-0000", key = key).andExpect {
                status { isCreated() }
                jsonPath("$.id") { value(added.toString()) }
            }
            addLab(admin, "invented reference LABORATORY").andExpect { invalid("ORDERS_REFERENCE_LAB_INVALID", "name", "Taken") }
            addLab(admin, " ").andExpect { invalid("ORDERS_REFERENCE_LAB_INVALID", "name", "Required") }
            addLab(admin, "Fixture Lab", city = "x".repeat(61)).andExpect { invalid("ORDERS_REFERENCE_LAB_INVALID", "city", "Size") }
            val second = addLab(admin, "Another Fixture Lab").andExpect { status { isCreated() } }.id()

            val bench = labs.staff(lab.tenant, StandardRole.TECHNOLOGIST)
            mvc.get(REFERENCE_LABS) { with(bench) }.andExpect {
                status { isOk() }
                jsonPath("$.items[*].id") { value(contains(second.toString(), added.toString())) }
            }
            retire(admin, added).andExpect {
                status { isOk() }
                jsonPath("$.retiredAt") { exists() }
            }
            retire(admin, added).andExpect { status { isOk() } }
            mvc.get(REFERENCE_LABS) { with(bench) }.andExpect { jsonPath("$.items[*].id") { value(contains(second.toString())) } }
            addLab(admin, "Invented Reference Laboratory").andExpect { status { isCreated() } }

            addLab(bench, "Bench Lab").andExpect { status { isForbidden() } }
            retire(bench, second).andExpect { status { isForbidden() } }
            mvc.get(REFERENCE_LABS) { with(labs.staff(lab.tenant, StandardRole.FRONT_DESK)) }.andExpect { status { isForbidden() } }
            retire(labs.staff(labs.withPricedTests().tenant, StandardRole.LAB_ADMIN), second).andExpect { status { isNotFound() } }
            labs.audited(lab.tenant, "orders.reference-lab") shouldContainExactly
                listOf(
                    "orders.reference-lab.added",
                    "orders.reference-lab.added",
                    "orders.reference-lab.retired",
                    "orders.reference-lab.added",
                )
        }

        @Test
        @Verifies("REQ-ORDR-009", "REQ-ORDR-010")
        fun `the bench sends accepted tests out once, and the visit names the reference lab`() {
            val lab = labs.withPricedTests()
            val referenceLab = referenceLab(lab.tenant)
            val (visit, items) = inProcess(lab)
            val bench = labs.staff(lab.tenant, StandardRole.TECHNOLOGIST)
            val key = UUID.randomUUID()

            val sent =
                send(bench, items, referenceLab, note = " Courier docket 0000 ", key = key).andExpect {
                    status { isCreated() }
                    jsonPath("$.items.length()") { value(2) }
                    jsonPath("$.items[0].status") { value("sent") }
                    jsonPath("$.items[0].note") { value("Courier docket 0000") }
                    jsonPath("$.items[0].visit.id") { value(visit.toString()) }
                    jsonPath("$.items[0].referenceLab.name") { value("Invented Reference Laboratory") }
                    jsonPath("$.items[0].dispatchedBy") { exists() }
                }.ids()
            send(bench, items, referenceLab, note = " Courier docket 0000 ", key = key).andExpect {
                status { isCreated() }
                jsonPath("$.items[*].id") { value(contains(*sent.map { it.toString() }.toTypedArray())) }
            }
            send(bench, items.take(1), referenceLab).andExpect {
                status { isUnprocessableContent() }
                jsonPath("$.code") { value("ORDERS_NOT_IN_PROCESS") }
            }
            mvc.get("$VISITS/$visit") { with(bench) }.andExpect {
                jsonPath("$.items[*].status") { value(contains("sent_out", "sent_out")) }
                jsonPath("$.items[*].sentOutTo") {
                    value(contains("Invented Reference Laboratory, Pune", "Invented Reference Laboratory, Pune"))
                }
            }
            mvc.get("$SEND_OUTS?status=sent") { with(bench) }.andExpect { jsonPath("$.items.length()") { value(2) } }
            labs.audited(lab.tenant, "orders.send-out") shouldContainExactly
                listOf("orders.send-out.dispatched", "orders.send-out.dispatched")
        }

        @Test
        @Verifies("REQ-ORDR-009")
        fun `the bench records the reference lab's report once, and those who send out open it`() {
            val lab = labs.withPricedTests()
            val (visit, items) = inProcess(lab)
            val bench = labs.staff(lab.tenant, StandardRole.TECHNOLOGIST)
            val sent = send(bench, items, referenceLab(lab.tenant)).andExpect { status { isCreated() } }.ids()

            receive(bench, sent[0], PDF, reference = "RL-0001").andExpect {
                status { isOk() }
                jsonPath("$.status") { value("received") }
                jsonPath("$.received.reference") { value("RL-0001") }
                jsonPath("$.received.contentType") { value("application/pdf") }
                jsonPath("$.received.sizeBytes") { value(PDF.size) }
            }
            receive(bench, sent[0], PDF).andExpect {
                status { isOk() }
                jsonPath("$.received.reference") { value("RL-0001") }
            }
            receive(bench, sent[0], PNG).andExpect {
                status { isUnprocessableContent() }
                jsonPath("$.code") { value("ORDERS_SEND_OUT_RECEIVED") }
            }
            receive(bench, sent[1], ByteArray(0)).andExpect { invalid("ORDERS_SEND_OUT_REPORT_INVALID", "file", "Empty") }
            receive(bench, sent[1], "<html></html>".toByteArray()).andExpect { invalid("ORDERS_SEND_OUT_REPORT_INVALID", "file", "Type") }
            receive(bench, sent[1], PNG, reference = "x".repeat(41)).andExpect {
                invalid("ORDERS_SEND_OUT_REPORT_INVALID", "reference", "Size")
            }
            mvc.get("$SEND_OUTS?status=received") {
                with(bench)
            }.andExpect { jsonPath("$.items[*].id") { value(contains(sent[0].toString())) } }
            mvc.get("$VISITS/$visit") {
                with(bench)
            }.andExpect { jsonPath("$.items[*].status") { value(containsInAnyOrder("result_received", "sent_out")) } }

            val opened =
                mvc.get("$SEND_OUTS/${sent[0]}/report") { with(labs.staff(lab.tenant, StandardRole.SIGNATORY)) }.andExpect {
                    status { isOk() }
                    content { contentType("application/pdf") }
                    header { string("Cache-Control", "no-store, private") }
                    header { string("X-Content-Type-Options", "nosniff") }
                    header { string("Content-Disposition", "inline; filename=\"reference-report-${sent[0]}.pdf\"") }
                }
            opened.andReturn().response.contentAsByteArray shouldBe PDF
            mvc.get("$SEND_OUTS/${sent[1]}/report") { with(bench) }.andExpect { status { isNotFound() } }
            labs.audited(lab.tenant, "orders.send-out") shouldContainExactly
                listOf(
                    "orders.send-out.dispatched",
                    "orders.send-out.dispatched",
                    "orders.send-out.received",
                    "orders.send-out.report-viewed",
                )
        }

        @Test
        @Verifies("REQ-ORDR-024")
        fun `a test the reference lab didn't do comes back with a reason, and is sent out again`() {
            val lab = labs.withPricedTests()
            val (visit, items) = inProcess(lab)
            val bench = labs.staff(lab.tenant, StandardRole.TECHNOLOGIST)
            val wrong = referenceLab(lab.tenant)
            val right =
                addLab(labs.staff(lab.tenant, StandardRole.LAB_ADMIN), "Another Fixture Lab").andExpect {
                    status { isCreated() }
                }.id()
            val byItem = send(bench, items, wrong).andExpect { status { isCreated() } }.byItem()
            val sent = items.map(byItem::getValue)

            giveBack(bench, sent[0], " ").andExpect { invalid("ORDERS_SEND_OUT_RETURN_INVALID", "reason", "Required") }
            repeat(2) {
                giveBack(bench, sent[0], " Sample haemolysed ").andExpect {
                    status { isOk() }
                    jsonPath("$.status") { value("returned") }
                    jsonPath("$.returned.reason") { value("Sample haemolysed") }
                }
            }
            receive(bench, sent[0], PDF).andExpect {
                status { isUnprocessableContent() }
                jsonPath("$.code") { value("ORDERS_SEND_OUT_PAST") }
            }
            labs.itemStatuses(bench, visit) shouldContainExactly listOf("in_process", "sent_out")

            send(bench, items.take(1), right).andExpect { status { isCreated() } }
            mvc.get("$VISITS/$visit") { with(bench) }.andExpect {
                jsonPath("$.items[0].sentOutTo") { value("Another Fixture Lab") }
            }
            mvc.get("$SEND_OUTS?status=returned") {
                with(bench)
            }.andExpect { jsonPath("$.items[*].id") { value(contains(sent[0].toString())) } }

            labs.cancelTests(labs.staff(lab.tenant, StandardRole.LAB_ADMIN), visit)
            mvc.get("$SEND_OUTS?status=sent") { with(bench) }.andExpect { jsonPath("$.items.length()") { value(0) } }
            giveBack(bench, sent[1], "Sample lost").andExpect {
                status { isUnprocessableContent() }
                jsonPath("$.code") { value("ORDERS_SEND_OUT_PAST") }
            }
            giveBack(labs.staff(lab.tenant, StandardRole.FRONT_DESK), sent[1], "Sample lost").andExpect { status { isForbidden() } }
        }

        @Test
        @Verifies("REQ-ORDR-024")
        fun `a sent-out test whose values were withdrawn can still be given back, once it has none`() {
            val lab = labs.withPricedTests()
            val (visit, items) = inProcess(lab)
            val bench = labs.staff(lab.tenant, StandardRole.TECHNOLOGIST)
            val sent = send(bench, items.take(1), referenceLab(lab.tenant)).andExpect { status { isCreated() } }.ids().single()
            val item = listOf(OrderItemId(items.first()))

            lab.tenant.asSystem { transactions.executeWithoutResult { orderItems.resulted(item) } }
            giveBack(bench, sent, "Wrong lab").andExpect {
                status { isUnprocessableContent() }
                jsonPath("$.code") { value("ORDERS_SEND_OUT_PAST") }
            }
            lab.tenant.asSystem { transactions.executeWithoutResult { orderItems.valuesWithdrawn(item) } }
            giveBack(bench, sent, "Wrong lab").andExpect {
                status { isOk() }
                jsonPath("$.status") { value("returned") }
            }
            labs.itemStatuses(bench, visit) shouldContainExactly listOf("in_process", "in_process")
        }

        @Test
        @Verifies("REQ-ORDR-009")
        fun `a test not yet accepted, of two visits, or at another site is not sent out, nor to a retired lab`() {
            val lab = labs.withPricedTests()
            val admin = labs.staff(lab.tenant, StandardRole.LAB_ADMIN)
            val referenceLab = referenceLab(lab.tenant)
            val bench = labs.staff(lab.tenant, StandardRole.TECHNOLOGIST)
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val ordered = items(bench, labs.visit(desk, labs.patient(desk), lab.tenant.siteId, lab.cbc))
            val (_, accepted) = inProcess(lab)
            val (_, otherVisit) = inProcess(lab)

            send(bench, ordered, referenceLab).andExpect {
                status { isUnprocessableContent() }
                jsonPath("$.code") { value("ORDERS_NOT_IN_PROCESS") }
            }
            send(bench, accepted.take(1) + otherVisit.take(1), referenceLab).andExpect {
                invalid("ORDERS_SEND_OUT_INVALID", "orderItemIds", "Visits")
            }
            send(bench, accepted, referenceLab, note = "x".repeat(201)).andExpect { invalid("ORDERS_SEND_OUT_INVALID", "note", "Size") }
            send(bench, accepted, UUID.randomUUID()).andExpect { invalid("ORDERS_SEND_OUT_INVALID", "referenceLabId", "Unknown") }
            send(bench, listOf(UUID.randomUUID()), referenceLab).andExpect { status { isNotFound() } }

            val elsewhere = labs.staff(lab.tenant, StandardRole.TECHNOLOGIST, labs.addSite(lab.tenant, "KOTH"))
            send(elsewhere, accepted, referenceLab).andExpect { status { isNotFound() } }
            mvc.get("$SEND_OUTS?status=sent") { with(elsewhere) }.andExpect { jsonPath("$.items.length()") { value(0) } }
            send(desk, accepted, referenceLab).andExpect { status { isForbidden() } }

            retire(admin, referenceLab).andExpect { status { isOk() } }
            send(bench, accepted, referenceLab).andExpect { invalid("ORDERS_SEND_OUT_INVALID", "referenceLabId", "Unknown") }
            labs.audited(lab.tenant, "orders.send-out").size shouldBe 0
        }

        private fun referenceLab(tenant: TestTenant): UUID =
            addLab(labs.staff(tenant, StandardRole.LAB_ADMIN), "Invented Reference Laboratory", city = "Pune")
                .andExpect { status { isCreated() } }
                .id()

        /** A visit for CBC and ABO whose one sample the lab accepted, once orders has heard so: the visit and its tests. */
        private fun inProcess(lab: PricedLab): Pair<UUID, List<UUID>> {
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val bench = labs.staff(lab.tenant, StandardRole.TECHNOLOGIST)
            val visit = labs.visit(desk, labs.patient(desk), lab.tenant.siteId, lab.cbc, lab.abo)
            val made =
                mvc
                    .post(SPECIMENS) { sendJson(desk, mapOf("visitId" to visit)) }
                    .andExpect { status { isCreated() } }
                    .andReturn()
                    .response.contentAsString
            val sample = UUID.fromString(JsonPath.read<List<String>>(made, "$.items[*].id").single())
            mvc.put("$SPECIMENS/$sample/collection") {
                with(desk)
                with(csrfToken())
            }.andExpect { status { isOk() } }
            listOf("receipt", "acceptance").forEach { step ->
                mvc.put("$SPECIMENS/$sample/$step") {
                    with(bench)
                    with(csrfToken())
                }.andExpect { status { isOk() } }
            }
            await().atMost(WAIT).until {
                val body = mvc.get("$VISITS/$visit") { with(bench) }.andReturn().response.contentAsString
                JsonPath.read<List<String>>(body, "$.items[*].status").all { it == "in_process" }
            }
            return visit to items(bench, visit)
        }

        private fun items(
            staff: RequestPostProcessor,
            visit: UUID,
        ): List<UUID> {
            val body = mvc.get("$VISITS/$visit") { with(staff) }.andReturn().response.contentAsString
            return JsonPath.read<List<String>>(body, "$.items[*].id").map(UUID::fromString)
        }

        private fun addLab(
            staff: RequestPostProcessor,
            name: String,
            city: String? = null,
            accreditation: String? = null,
            key: UUID = UUID.randomUUID(),
        ): ResultActionsDsl =
            mvc.post(REFERENCE_LABS) {
                sendJson(staff, mapOf("name" to name, "city" to city, "accreditation" to accreditation), key)
            }

        private fun retire(
            staff: RequestPostProcessor,
            referenceLab: UUID,
        ): ResultActionsDsl =
            mvc.put("$REFERENCE_LABS/$referenceLab/retirement") {
                with(staff)
                with(csrfToken())
            }

        private fun send(
            staff: RequestPostProcessor,
            items: List<UUID>,
            referenceLab: UUID,
            note: String? = null,
            key: UUID = UUID.randomUUID(),
        ): ResultActionsDsl =
            mvc.post(SEND_OUTS) {
                sendJson(staff, mapOf("orderItemIds" to items, "referenceLabId" to referenceLab, "note" to note), key)
            }

        private fun giveBack(
            staff: RequestPostProcessor,
            sendOut: UUID,
            reason: String,
        ): ResultActionsDsl =
            mvc.put("$SEND_OUTS/$sendOut/return") {
                with(staff)
                with(csrfToken())
                contentType = MediaType.APPLICATION_JSON
                content = json.writeValueAsString(mapOf("reason" to reason))
            }

        private fun receive(
            staff: RequestPostProcessor,
            sendOut: UUID,
            content: ByteArray,
            reference: String? = null,
        ): ResultActionsDsl =
            mvc.multipart(HttpMethod.PUT, "$SEND_OUTS/$sendOut/receipt") {
                file(MockMultipartFile("file", "report.pdf", "application/pdf", content))
                reference?.let { param("reference", it) }
                with(staff)
                with(csrfToken())
            }

        private fun org.springframework.test.web.servlet.MockHttpServletRequestDsl.sendJson(
            staff: RequestPostProcessor,
            body: Map<String, Any?>,
            key: UUID = UUID.randomUUID(),
        ) {
            with(staff)
            with(csrfToken())
            header("Idempotency-Key", key)
            contentType = MediaType.APPLICATION_JSON
            content = json.writeValueAsString(body.filterValues { it != null })
        }

        private fun org.springframework.test.web.servlet.MockMvcResultMatchersDsl.invalid(
            code: String,
            field: String,
            reason: String,
        ) {
            status { isBadRequest() }
            jsonPath("$.code") { value(code) }
            jsonPath("$.errors[0].field") { value(field) }
            jsonPath("$.errors[0].code") { value(reason) }
        }

        private fun ResultActionsDsl.id(): UUID = UUID.fromString(JsonPath.read(andReturn().response.contentAsString, "$.id"))

        /** The ID of each send-out, by the test it is of. */
        private fun ResultActionsDsl.byItem(): Map<UUID, UUID> =
            JsonPath.read<List<Map<String, Any>>>(andReturn().response.contentAsString, "$.items[*]").associate {
                UUID.fromString(it["orderItemId"] as String) to UUID.fromString(it["id"] as String)
            }

        private fun ResultActionsDsl.ids(): List<UUID> =
            JsonPath.read<List<String>>(andReturn().response.contentAsString, "$.items[*].id").map(UUID::fromString)

        private companion object {
            const val REFERENCE_LABS = "/api/v1/orders/reference-labs"
            const val SEND_OUTS = "/api/v1/orders/send-outs"
            const val VISITS = "/api/v1/orders/visits"
            const val SPECIMENS = "/api/v1/specimen/specimens"
            val WAIT: Duration = Duration.ofSeconds(10)

            /** The first bytes of a PDF and a PNG, then invented ones: no one's report. */
            val PDF = "%PDF-1.7\n% invented reference report\n".toByteArray()
            val PNG = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 5, 6, 7)
        }
    }

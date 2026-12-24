package com.labos.specimen.internal.web

import com.jayway.jsonpath.JsonPath
import com.labos.connect.protocol.Print
import com.labos.platform.StandardRole
import com.labos.specimen.internal.domain.SampleId
import com.labos.test.IntegrationTest
import com.labos.test.PricedLab
import com.labos.test.TestDevices
import com.labos.test.TestLabs
import com.labos.test.csrfToken
import com.labos.testkit.Verifies
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.hamcrest.Matchers.contains
import org.hamcrest.Matchers.everyItem
import org.hamcrest.Matchers.`is`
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
import java.nio.charset.StandardCharsets
import java.time.Duration
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

/** The downtime kit's labels, and back-entering the samples of an outage (ADR-092). Invented sample IDs. */
@IntegrationTest
internal class DowntimeApiTest
    @Autowired
    constructor(
        private val mvc: MockMvc,
        private val labs: TestLabs,
        private val devices: TestDevices,
        private val json: JsonMapper,
    ) {
        @Test
        @Verifies("REQ-SPEC-014")
        fun `the lab admin reserves a downtime block that labelling never draws from, and prints its labels`() {
            val lab = labs.withPricedTests()
            val admin = labs.staff(lab.tenant, StandardRole.LAB_ADMIN)
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val patient = labs.patient(desk)
            // The site's first labels open its normal block.
            makeLabels(desk, labs.visit(desk, patient, lab.tenant.siteId, lab.cbc))

            reserve(desk, lab, BLOCK).andExpect { status { isForbidden() } }
            reserve(admin, lab, MIN_SIZE - 1).andExpect { invalid("SPECIMEN_DOWNTIME_BLOCK_INVALID", "size", "Range") }
            reserve(admin, lab, BLOCK, site = UUID.randomUUID()).andExpect {
                invalid("SPECIMEN_DOWNTIME_BLOCK_INVALID", "siteId", "Unavailable")
            }
            val reserved = reserve(admin, lab, BLOCK)
            reserved.andExpect {
                status { isCreated() }
                jsonPath("$.size") { value(BLOCK) }
                jsonPath("$.used") { value(0) }
            }
            val block = UUID.fromString(reserved.read("$.id"))
            val first = serial(reserved.read("$.firstSampleId"))
            val last = serial(reserved.read("$.lastSampleId"))
            last - first + 1 shouldBe BLOCK

            // Labelling goes on from the normal block, never into the downtime one.
            val labelled = makeLabels(desk, labs.visit(desk, patient, lab.tenant.siteId, lab.cbc)).single()
            (serial(labelled) in first..last) shouldBe false
            // A second downtime block starts after the first.
            serial(reserve(admin, lab, MIN_SIZE).read("$.firstSampleId")) shouldBeGreaterThan last

            mvc.get(BLOCKS) { with(admin) }.andExpect {
                status { isOk() }
                jsonPath("$.items[1].id") { value(block.toString()) }
            }
            mvc.get(BLOCKS) { with(desk) }.andExpect { status { isForbidden() } }

            val agent = devices.agent(lab.tenant, admin)
            val printer = devices.printer(admin, agent.deviceId)
            printRun(admin, block, printer, from = 2, to = BLOCK + 1).andExpect { invalid("SPECIMEN_LABEL_RUN_INVALID", "to", "Range") }
            printRun(admin, UUID.randomUUID(), printer).andExpect { status { isNotFound() } }
            agent.connect().use { channel ->
                channel.hello()
                printRun(admin, block, printer, from = 2, to = 4).andExpect {
                    status { isCreated() }
                    jsonPath("$.firstSampleId") { value(SampleId.of(first + 1).value) }
                    jsonPath("$.lastSampleId") { value(SampleId.of(first + 3).value) }
                }
                val zpl = String(channel.next<Print>().second.bytes(), StandardCharsets.US_ASCII)
                Regex("\\^XA").findAll(zpl).count() shouldBe 3
                zpl shouldContain "^BCN,60,N,N,N,A^FD${SampleId.of(first + 1).value}^FS"
                zpl shouldContain "^FH^FDDOWNTIME^FS"
                zpl shouldContain "^FH^FD${lab.siteCode}^FS"
                channel.messageWithin(Duration.ofSeconds(1)) shouldBe null
            }
            labs.audited(lab.tenant, "specimen.downtime-block") shouldContainExactly List(2) { "specimen.downtime-block.reserved" }
            labs.audited(lab.tenant, "specimen.downtime-labels") shouldContainExactly listOf("specimen.downtime-labels.printed")
        }

        @Test
        @Verifies("REQ-SPEC-015", "REQ-ORDR-012")
        fun `the desk back-enters an outage's samples with their pre-printed IDs and real times, and the bench accepts them`() {
            val outage = outage()
            val (lab, admin, desk) = outage
            val (first, collectedAt, receivedAt) = Triple(outage.first, outage.collectedAt, outage.receivedAt)

            val collector = labs.tenants.addStaff(lab.tenant, StandardRole.PHLEBOTOMIST).userId.value
            val plan = mvc.get("$BACK_ENTRIES/${outage.visit}") { with(desk) }
            val collectorName =
                JsonPath.read<List<String>>(
                    plan.andReturn().response.contentAsString,
                    "$.collectors[?(@.id == '$collector')].name",
                ).single()
            plan.andExpect {
                status { isOk() }
                jsonPath("$.items[*].position") { value(contains(1, 2)) }
                jsonPath("$.items[1].tube") { value("fluoride") }
                jsonPath("$.items[1].testNames[0]") { value("Test GLU") }
            }
            val entered =
                backEnter(
                    desk,
                    outage.visit,
                    tube(2, SampleId.of(first + 1).value, collectedAt, receivedAt),
                    tube(1, SampleId.of(first).value, collectedAt, receivedAt) + ("collectedBy" to collector),
                )
            entered.andExpect {
                status { isCreated() }
                jsonPath("$.items[*].sampleId") { value(contains(SampleId.of(first).value, SampleId.of(first + 1).value)) }
                jsonPath("$.items[*].status") { value(everyItem(`is`("received"))) }
                jsonPath("$.items[*].entryMode") { value(everyItem(`is`("back_entry"))) }
                jsonPath("$.items[0].collected.at") { value(collectedAt.toString()) }
                jsonPath("$.items[0].collected.by") { value(collectorName) }
                // The form didn't say who collected the other: nobody is, least of all whoever entered it.
                jsonPath("$.items[1].collected.by") { doesNotExist() }
                jsonPath("$.items[0].received.at") { value(receivedAt.toString()) }
                jsonPath("$.items[0].recordedAt") { exists() }
            }
            backEnter(desk, outage.visit, tube(1, SampleId.of(first + 2).value, collectedAt, receivedAt)).andExpect {
                refused("SPECIMEN_VISIT_LABELLED")
            }
            val another = backEnteredVisit(desk, lab, outage.patient, outage.occurredAt, lab.cbc)
            backEnter(desk, another, tube(1, SampleId.of(first).value, collectedAt, receivedAt)).andExpect {
                invalid("SPECIMEN_BACK_ENTRY_INVALID", "samples[0].sampleId", "Used")
            }

            // The bench accepts a back-entered sample as any sample.
            mvc
                .put("$SPECIMENS/${entered.read("$.items[0].id")}/acceptance") {
                    with(labs.staff(lab.tenant, StandardRole.TECHNOLOGIST))
                    with(csrfToken())
                }.andExpect {
                    status { isOk() }
                    jsonPath("$.status") { value("accepted") }
                    jsonPath("$.entryMode") { value("back_entry") }
                }
            mvc.get(BLOCKS) { with(admin) }.andExpect { jsonPath("$.items[0].used") { value(2) } }
            labs.audited(lab.tenant, "specimen.sample") shouldContainExactly
                listOf("specimen.sample.back-entered", "specimen.sample.back-entered", "specimen.sample.accepted")
        }

        @Test
        @Verifies("REQ-SPEC-015")
        fun `back-entry takes only a back-entered visit's tubes, each with an unused downtime ID and times in order`() {
            val outage = outage()
            val (lab, _, desk) = outage
            val (first, collectedAt, receivedAt) = Triple(outage.first, outage.collectedAt, outage.receivedAt)

            mvc.get("$BACK_ENTRIES/${outage.visit}") { with(labs.staff(lab.tenant, StandardRole.PHLEBOTOMIST)) }.andExpect {
                status { isForbidden() }
            }
            val live = labs.visit(desk, outage.patient, lab.tenant.siteId, lab.cbc)
            mvc.get("$BACK_ENTRIES/$live") { with(desk) }.andExpect { refused("SPECIMEN_VISIT_NOT_BACK_ENTERED") }

            val normal = makeLabels(desk, live).single()
            val checkDigitTypo = SampleId.of(first).value.dropLast(1) + ((SampleId.of(first).value.last() - '0' + 1) % 10)
            backEnter(
                desk,
                outage.visit,
                tube(1, normal, collectedAt, receivedAt),
                tube(2, checkDigitTypo, outage.occurredAt.minusSeconds(60), receivedAt),
            ).andExpect {
                status { isBadRequest() }
                jsonPath("$.code") { value("SPECIMEN_BACK_ENTRY_INVALID") }
                jsonPath("$.errors[*].field") { value(contains("samples[0].sampleId", "samples[1].sampleId", "samples[1].collectedAt")) }
                jsonPath("$.errors[*].code") { value(contains("NotDowntime", "CheckDigit", "Range")) }
            }
            backEnter(desk, outage.visit, tube(1, SampleId.of(first).value, collectedAt, receivedAt)).andExpect {
                invalid("SPECIMEN_BACK_ENTRY_INVALID", "samples", "Tubes")
            }
            // A technologist doesn't collect.
            val bench = labs.tenants.addStaff(lab.tenant, StandardRole.TECHNOLOGIST).userId.value
            backEnter(
                desk,
                outage.visit,
                tube(1, SampleId.of(first).value, collectedAt, receivedAt) + ("collectedBy" to bench),
                tube(2, SampleId.of(first + 1).value, collectedAt, receivedAt),
            ).andExpect { invalid("SPECIMEN_BACK_ENTRY_INVALID", "samples[0].collectedBy", "Unavailable") }
            backEnter(
                desk,
                outage.visit,
                tube(1, SampleId.of(first).value, collectedAt, collectedAt.minusSeconds(1)),
                tube(2, SampleId.of(first).value, collectedAt, receivedAt),
            ).andExpect {
                jsonPath("$.errors[*].field") { value(contains("samples[0].receivedAt", "samples[1].sampleId")) }
                jsonPath("$.errors[*].code") { value(contains("Range", "Duplicate")) }
            }
            labs.audited(lab.tenant, "specimen.sample") shouldContainExactly listOf("specimen.sample.labelled")
        }

        /**
         * A lab with a downtime block, and a visit for a CBC and a glucose done on paper three hours ago,
         * its tubes collected 10 minutes and received 40 minutes after.
         */
        private fun outage(): Outage {
            val lab = labs.withPricedTests()
            val admin = labs.staff(lab.tenant, StandardRole.LAB_ADMIN)
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val glucose = labs.pricedTest(lab.tenant, "GLU", PRICE, tube = "fluoride")
            val patient = labs.patient(desk)
            val first = serial(reserve(admin, lab, BLOCK).read("$.firstSampleId"))
            val occurredAt = Instant.now().minus(3, ChronoUnit.HOURS).truncatedTo(ChronoUnit.SECONDS)
            return Outage(
                lab = lab,
                admin = admin,
                desk = desk,
                patient = patient,
                first = first,
                occurredAt = occurredAt,
                visit = backEnteredVisit(desk, lab, patient, occurredAt, lab.cbc, glucose),
            )
        }

        private data class Outage(
            val lab: PricedLab,
            val admin: RequestPostProcessor,
            val desk: RequestPostProcessor,
            val patient: UUID,
            /** The serial of the block's first sample ID. */
            val first: Int,
            val occurredAt: Instant,
            val visit: UUID,
        ) {
            val collectedAt: Instant get() = occurredAt.plus(10, ChronoUnit.MINUTES)
            val receivedAt: Instant get() = occurredAt.plus(40, ChronoUnit.MINUTES)
        }

        /** A visit back-entered from a paper form of its own: a form's number is entered once at a site (REQ-ORDR-017). */
        private fun backEnteredVisit(
            desk: RequestPostProcessor,
            lab: PricedLab,
            patient: UUID,
            occurredAt: Instant,
            vararg tests: UUID,
        ): UUID =
            labs.visit(
                desk,
                patient,
                lab.tenant.siteId,
                *tests,
                backEntry = mapOf("occurredAt" to occurredAt.toString(), "paperReference" to "DT-${paperForms.incrementAndGet()}"),
            )

        private val paperForms = AtomicInteger(PAPER_FORMS_FROM)

        private fun tube(
            position: Int,
            sampleId: String,
            collectedAt: Instant,
            receivedAt: Instant,
        ): Map<String, Any> =
            mapOf(
                "position" to position,
                "sampleId" to sampleId,
                "collectedAt" to collectedAt.toString(),
                "receivedAt" to receivedAt.toString(),
            )

        private fun backEnter(
            staff: RequestPostProcessor,
            visit: UUID,
            vararg tubes: Map<String, Any>,
        ): ResultActionsDsl = mvc.post("$BACK_ENTRIES/$visit") { send(staff, mapOf("samples" to tubes.toList())) }

        private fun reserve(
            staff: RequestPostProcessor,
            lab: PricedLab,
            size: Int,
            site: UUID = lab.tenant.siteId.value,
        ): ResultActionsDsl = mvc.post(BLOCKS) { send(staff, mapOf("siteId" to site, "size" to size)) }

        private fun printRun(
            staff: RequestPostProcessor,
            block: UUID,
            printer: UUID,
            from: Int? = null,
            to: Int? = null,
        ): ResultActionsDsl =
            mvc.post("$BLOCKS/$block/label-prints") {
                send(staff, mapOf("printerId" to printer, "from" to from, "to" to to))
            }

        /** Makes [visit]'s labels; gives each sample's sample ID, in the order of draw. */
        private fun makeLabels(
            desk: RequestPostProcessor,
            visit: UUID,
        ): List<String> =
            JsonPath.read(
                mvc
                    .post(SPECIMENS) { send(desk, mapOf("visitId" to visit)) }
                    .andExpect { status { isCreated() } }
                    .andReturn()
                    .response.contentAsString,
                "$.items[*].sampleId",
            )

        private fun MockHttpServletRequestDsl.send(
            staff: RequestPostProcessor,
            body: Map<String, Any?>,
        ) {
            with(staff)
            with(csrfToken())
            header("Idempotency-Key", UUID.randomUUID())
            contentType = MediaType.APPLICATION_JSON
            content = json.writeValueAsString(body.filterValues { it != null })
        }

        private fun MockMvcResultMatchersDsl.refused(code: String) {
            status { isUnprocessableContent() }
            jsonPath("$.code") { value(code) }
        }

        private fun MockMvcResultMatchersDsl.invalid(
            code: String,
            field: String,
            reason: String,
        ) {
            status { isBadRequest() }
            jsonPath("$.code") { value(code) }
            jsonPath("$.errors[0].field") { value(field) }
            jsonPath("$.errors[0].code") { value(reason) }
        }

        private fun ResultActionsDsl.read(path: String): String = JsonPath.read(andReturn().response.contentAsString, path)

        private fun serial(sampleId: String): Int = sampleId.take(SERIAL_DIGITS).toInt()

        private companion object {
            const val SPECIMENS = "/api/v1/specimen/specimens"
            const val BLOCKS = "/api/v1/specimen/downtime-blocks"
            const val BACK_ENTRIES = "/api/v1/specimen/back-entries"
            const val BLOCK = 60
            const val PAPER_FORMS_FROM = 41
            const val MIN_SIZE = 50
            const val PRICE = 20_000L
            const val SERIAL_DIGITS = 9
        }
    }

package com.labos.specimen.internal.web

import com.jayway.jsonpath.JsonPath
import com.labos.connect.protocol.Print
import com.labos.platform.IST
import com.labos.platform.StandardRole
import com.labos.specimen.internal.domain.Labels
import com.labos.test.IntegrationTest
import com.labos.test.TestDevices
import com.labos.test.TestLabs
import com.labos.test.csrfToken
import com.labos.testkit.Verifies
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldStartWith
import org.hamcrest.Matchers.contains
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.MockMvcResultMatchersDsl
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.request.RequestPostProcessor
import tools.jackson.databind.json.JsonMapper
import java.nio.charset.StandardCharsets
import java.time.Duration
import java.time.LocalDate
import java.util.UUID

/** Printing a visit's labels on its site's label printer, through Lab Connect (ADR-042). */
@IntegrationTest
internal class LabelPrintApiTest
    @Autowired
    constructor(
        private val mvc: MockMvc,
        private val labs: TestLabs,
        private val devices: TestDevices,
        private val json: JsonMapper,
    ) {
        @Test
        @Verifies("REQ-SPEC-005")
        fun `the desk prints a visit's labels on its site's printer, each with two patient identifiers`() {
            val lab = labs.withPricedTests()
            val admin = labs.staff(lab.tenant, StandardRole.LAB_ADMIN)
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val glucose = labs.pricedTest(lab.tenant, "GLU", PRICE, tube = "fluoride")
            val visit = labs.visit(desk, labs.patient(desk), lab.tenant.siteId, lab.cbc, lab.abo, glucose)
            val samples = makeLabels(desk, visit)
            val agent = devices.agent(lab.tenant, admin)
            val printer = devices.printer(admin, agent.deviceId)
            val key = UUID.randomUUID()

            agent.connect().use { channel ->
                channel.hello()
                val printed = printLabels(desk, visit, printer, key = key)
                printed.andExpect {
                    status { isCreated() }
                    jsonPath("$.printer.id") { value(printer.toString()) }
                    jsonPath("$.printer.name") { value("Desk label printer") }
                    jsonPath("$.sampleIds") { value(contains(*samples.map { it.second }.toTypedArray())) }
                }
                val job = printed.read("$.printJobId")
                val (message, print) = channel.next<Print>()
                message.id.toString() shouldBe job
                val zpl = String(print.bytes(), StandardCharsets.US_ASCII)
                Regex("\\^XA").findAll(zpl).count() shouldBe 2
                zpl shouldContain "^FH^FDTEST PATIENT^FS"
                zpl shouldContain " F $AGE^FS"
                samples.forEach { (_, sampleId) -> zpl shouldContain "^BCN,60,N,N,N,A^FD$sampleId^FS" }
                zpl shouldContain "^FH^FDCBC ABO^FS"
                zpl shouldContain "^FH^FDGLU^FS"
                printLabels(desk, visit, printer, key = key).andExpect { jsonPath("$.printJobId") { value(job) } }
                channel.messageWithin(Duration.ofSeconds(1)) shouldBe null

                // A reprint of one tube.
                printLabels(desk, visit, printer, only = listOf(samples[1].first)).andExpect {
                    status { isCreated() }
                    jsonPath("$.sampleIds") { value(contains(samples[1].second)) }
                }
                val reprint = String(channel.next<Print>().second.bytes(), StandardCharsets.US_ASCII)
                Regex("\\^XA").findAll(reprint).count() shouldBe 1
                reprint shouldContain "2_2F2^FS"
            }
            labs.audited(lab.tenant, "specimen.label") shouldContainExactly List(3) { "specimen.label.printed" }
        }

        @Test
        @Verifies("REQ-SPEC-005")
        fun `a TSPL printer gets TSPL, and labels print only for a labelled visit, on a printer at its site`() {
            val lab = labs.withPricedTests()
            val admin = labs.staff(lab.tenant, StandardRole.LAB_ADMIN)
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val patient = labs.patient(desk)
            val visit = labs.visit(desk, patient, lab.tenant.siteId, lab.cbc)
            val agent = devices.agent(lab.tenant, admin)
            val tspl = devices.printer(admin, agent.deviceId, language = "tspl")

            printLabels(desk, visit, tspl).andExpect { refused("SPECIMEN_VISIT_NOT_LABELLED") }
            makeLabels(desk, visit)
            agent.connect().use { channel ->
                channel.hello()
                printLabels(desk, visit, tspl).andExpect { status { isCreated() } }
                String(channel.next<Print>().second.bytes(), StandardCharsets.US_ASCII) shouldStartWith "SIZE 50 mm,25 mm\r\n"
            }

            val kothrud = labs.addSite(lab.tenant, "KOTH")
            val elsewhere = devices.printer(admin, devices.agent(lab.tenant, admin, site = kothrud).deviceId)
            printLabels(desk, visit, elsewhere).andExpect { refused("SPECIMEN_PRINTER_ELSEWHERE") }
            val other = makeLabels(desk, labs.visit(desk, patient, lab.tenant.siteId, lab.cbc))
            printLabels(desk, visit, tspl, only = listOf(other.single().first)).andExpect { refused("SPECIMEN_NOT_OF_VISIT") }
            printLabels(desk, visit, UUID.randomUUID()).andExpect { status { isNotFound() } }
            printLabels(labs.staff(lab.tenant, StandardRole.TECHNOLOGIST), visit, tspl).andExpect { status { isForbidden() } }
            printLabels(labs.staff(lab.tenant, StandardRole.FRONT_DESK, site = kothrud), visit, elsewhere).andExpect {
                status { isNotFound() }
            }
        }

        /** Makes [visit]'s labels; gives each sample's ID and sample ID, in the order of draw. */
        private fun makeLabels(
            desk: RequestPostProcessor,
            visit: UUID,
        ): List<Pair<UUID, String>> {
            val body =
                mvc
                    .post(SPECIMENS) { send(desk, mapOf("visitId" to visit)) }
                    .andExpect { status { isCreated() } }
                    .andReturn()
                    .response.contentAsString
            val ids = JsonPath.read<List<String>>(body, "$.items[*].id")
            val sampleIds = JsonPath.read<List<String>>(body, "$.items[*].sampleId")
            return ids.map(UUID::fromString).zip(sampleIds)
        }

        private fun printLabels(
            staff: RequestPostProcessor,
            visit: UUID,
            printer: UUID,
            only: List<UUID>? = null,
            key: UUID = UUID.randomUUID(),
        ): ResultActionsDsl =
            mvc.post(LABEL_PRINTS) {
                send(staff, mapOf("visitId" to visit, "printerId" to printer, "specimenIds" to only), key)
            }

        private fun org.springframework.test.web.servlet.MockHttpServletRequestDsl.send(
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

        private fun MockMvcResultMatchersDsl.refused(code: String) {
            status { isUnprocessableContent() }
            jsonPath("$.code") { value(code) }
        }

        private fun ResultActionsDsl.read(path: String): String = JsonPath.read(andReturn().response.contentAsString, path)

        private companion object {
            const val SPECIMENS = "/api/v1/specimen/specimens"
            const val LABEL_PRINTS = "/api/v1/specimen/label-prints"
            const val PRICE = 20_000L
            const val MID_YEAR_MONTH = 7

            /** The age the invented patient, who gave their birth year only, shows on a label today. */
            val AGE = Labels.age(LocalDate.of(TestLabs.BIRTH_YEAR, MID_YEAR_MONTH, 1), LocalDate.now(IST))
        }
    }

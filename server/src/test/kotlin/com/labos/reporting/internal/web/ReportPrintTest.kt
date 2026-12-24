package com.labos.reporting.internal.web

import com.jayway.jsonpath.JsonPath
import com.labos.connect.protocol.Ack
import com.labos.connect.protocol.PrintDocument
import com.labos.platform.StandardRole
import com.labos.test.IntegrationTest
import com.labos.test.ReadyReport
import com.labos.test.TestAgent
import com.labos.test.TestDevices
import com.labos.test.TestLabs
import com.labos.test.TestReports
import com.labos.test.csrfToken
import com.labos.test.golden.RenderedPdf
import com.labos.testkit.Verifies
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.awaitility.Awaitility.await
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.put
import org.springframework.test.web.servlet.request.RequestPostProcessor
import tools.jackson.databind.json.JsonMapper
import java.time.Duration
import java.util.UUID

/**
 * Printing a signed report through Lab Connect (REQ-REPT-024, ADR-082): on a report printer at the
 * report's site, as signed or as its copy for the lab's letterhead. Invented patients and values,
 * placeholder ranges: not a medical report.
 */
@IntegrationTest
internal class ReportPrintTest
    @Autowired
    constructor(
        private val mvc: MockMvc,
        private val reports: TestReports,
        private val labs: TestLabs,
        private val devices: TestDevices,
        private val json: JsonMapper,
    ) {
        @Test
        @Verifies("REQ-REPT-024", "REQ-REPT-030", "REQ-CONN-010", "REQ-ORDR-014")
        fun `the desk prints the signed report on a report printer at its site, as signed or on letterhead`() {
            val lab = reports.lab()
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val admin = labs.staff(lab.tenant, StandardRole.LAB_ADMIN)
            val report = reports.ready(lab, labs.patient(desk))
            val agent = devices.agent(lab.tenant, admin, name = "Reception PC")
            val printer = devices.reportPrinter(admin, agent.deviceId)
            val labelPrinter = devices.printer(admin, agent.deviceId)

            print(desk, report, printer).andExpect {
                status { isConflict() }
                jsonPath("$.code") { value("REPORTING_REPORT_NOT_AUTHORISED") }
            }
            reports.sign(lab, report.id)
            labs.itemStatuses(desk, report.visitId) shouldBe listOf("authorised")

            val key = UUID.randomUUID()
            val printed =
                print(desk, report, printer, copies = 2, key = key)
                    .andExpect {
                        status { isCreated() }
                        jsonPath("$.printer.name") { value("Reception laser") }
                        jsonPath("$.versionNumber") { value(1) }
                    }.read("$.printJobId")
            print(desk, report, printer, copies = 2, key = key).andExpect { jsonPath("$.printJobId") { value(printed) } }
            mvc.get("$PRINT_JOBS/$printed") { with(desk) }.andExpect { jsonPath("$.status") { value("waiting") } }
            // Queued isn't printed: the tests are Released once the printer's device says a job came out.
            labs.itemStatuses(desk, report.visitId) shouldBe listOf("authorised")

            val signatory = labs.staff(lab.tenant, StandardRole.SIGNATORY)
            val version =
                JsonPath.read<String>(
                    mvc.get("$REPORTS/${report.id}") {
                        with(signatory)
                    }.andReturn().response.contentAsString,
                    "$.versions[0].id",
                )
            val signed = mvc.get("$REPORTS/${report.id}/versions/$version/pdf") { with(signatory) }.andReturn().response.contentAsByteArray

            print(desk, report, printer, stationery = "letterhead").andExpect {
                status { isConflict() }
                jsonPath("$.code") { value("REPORTING_LETTERHEAD_NOT_SET") }
            }
            giveLetterhead(admin)
            deliveries(desk, report).let { JsonPath.read<Boolean>(it, "$.letterhead") shouldBe true }
            print(desk, report, printer, stationery = "letterhead").andExpect { status { isCreated() } }

            receivesBoth(agent, printed, signed) {
                await().atMost(WAIT).until { printStatus(desk, printed) == "failed" }
                labs.itemStatuses(desk, report.visitId) shouldBe listOf("authorised")
            }
            await().atMost(WAIT).until { labs.itemStatuses(desk, report.visitId) == listOf("released") }
            // On paper, the patient has it: the desk has no one left to give it to.
            JsonPath.read<List<Any>>(deliveries(desk, report), "$.handovers") shouldBe emptyList()

            print(desk, report, labelPrinter).andExpect { status { isNotFound() } }
            print(desk, report, printer, copies = 6).andExpect { status { isBadRequest() } }
            val elsewhere = devices.agent(lab.tenant, admin, labs.addSite(lab.tenant, "KOTH"), "Kothrud PC")
            print(desk, report, devices.reportPrinter(admin, elsewhere.deviceId)).andExpect {
                status { isUnprocessableContent() }
                jsonPath("$.code") { value("REPORTING_PRINTER_ELSEWHERE") }
            }
            print(labs.staff(lab.tenant, StandardRole.TECHNOLOGIST), report, printer).andExpect { status { isForbidden() } }
            labs.audited(lab.tenant, "reporting.report") shouldContain "reporting.report.printed"
        }

        @Test
        @Verifies("REQ-REPT-024")
        fun `a report held for dues doesn't print, and one with a sensitive test prints only for staff who may see it`() {
            val lab = reports.lab(sensitive = true)
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val admin = labs.staff(lab.tenant, StandardRole.LAB_ADMIN)
            val report = reports.ready(lab, labs.patient(desk))
            val printer = devices.reportPrinter(admin, devices.agent(lab.tenant, admin, name = "Reception PC").deviceId)
            reports.sign(lab, report.id)

            print(desk, report, printer).andExpect {
                status { isForbidden() }
                jsonPath("$.code") { value("PLATFORM_PERMISSION_DENIED") }
            }
            labs.audited(lab.tenant, "reporting.report") shouldNotContain "reporting.report.printed"
            val signatory = labs.staff(lab.tenant, StandardRole.SIGNATORY)
            print(signatory, report, printer).andExpect { status { isCreated() } }
            labs.audited(lab.tenant, "reporting.report").let {
                it shouldContain "reporting.report.viewed"
                it shouldContain "reporting.report.printed"
            }

            mvc.put(DELIVERY_SETTINGS) {
                send(admin, mapOf("automatic" to true, "linkDays" to LINK_DAYS, "holdForDues" to true))
                header("If-Match", "\"0\"")
            }.andExpect { status { isOk() } }
            mvc.post(BILLS) {
                send(desk, mapOf("visitId" to report.visitId))
                header("Idempotency-Key", UUID.randomUUID())
            }.andExpect { status { isCreated() } }
            print(signatory, report, printer).andExpect {
                status { isUnprocessableContent() }
                jsonPath("$.code") { value("REPORTING_REPORT_HELD_FOR_DUES") }
            }
        }

        /**
         * [agent] is sent the plain print [printed] of the [signed] PDF, which its printer fails, then
         * the print on letterhead, which comes out; [afterFailure] runs between the two.
         */
        private fun receivesBoth(
            agent: TestAgent,
            printed: String,
            signed: ByteArray,
            afterFailure: () -> Unit,
        ) {
            agent.connect().use { channel ->
                channel.hello()
                val (first, plain) = channel.next<PrintDocument>()
                first.id.toString() shouldBe printed
                plain.queue shouldBe "Reception laser"
                plain.tray shouldBe "Tray 2"
                plain.copies shouldBe 2
                plain.bytes() shouldBe signed
                val (second, onLetterhead) = channel.next<PrintDocument>()
                onLetterhead.copies shouldBe 1
                RenderedPdf.of(onLetterhead.bytes()).text shouldContain
                    "Printed on the lab's letterhead from its electronically signed report"
                channel.send(Ack.failed(first.id, "Paper out"))
                afterFailure()
                channel.send(Ack.done(second.id))
            }
        }

        private fun printStatus(
            staff: RequestPostProcessor,
            job: String,
        ): String = JsonPath.read(mvc.get("$PRINT_JOBS/$job") { with(staff) }.andReturn().response.contentAsString, "$.status")

        private fun print(
            staff: RequestPostProcessor,
            report: ReadyReport,
            printer: UUID,
            copies: Int = 1,
            stationery: String = "plain",
            key: UUID = UUID.randomUUID(),
        ): ResultActionsDsl =
            mvc.post("$VISITS/${report.visitId}/report-prints") {
                send(staff, mapOf("printerId" to printer, "copies" to copies, "stationery" to stationery))
                header("Idempotency-Key", key)
            }

        private fun deliveries(
            staff: RequestPostProcessor,
            report: ReadyReport,
        ): String = mvc.get("$VISITS/${report.visitId}/deliveries") { with(staff) }.andReturn().response.contentAsString

        /** The lab [admin] gives the margins of its pre-printed letterhead (ADR-077). */
        private fun giveLetterhead(admin: RequestPostProcessor) {
            mvc.put(REPORT_SETTINGS) {
                with(admin)
                with(csrfToken())
                header("If-Match", "\"0\"")
                contentType = MediaType.APPLICATION_JSON
                content = """{"earlierResults":0,"letterhead":{"topMm":45,"bottomMm":25}}"""
            }.andExpect { status { isOk() } }
        }

        private fun org.springframework.test.web.servlet.MockHttpServletRequestDsl.send(
            staff: RequestPostProcessor,
            body: Map<String, Any?>,
        ) {
            with(staff)
            with(csrfToken())
            contentType = MediaType.APPLICATION_JSON
            content = json.writeValueAsString(body)
        }

        private fun ResultActionsDsl.read(path: String): String = JsonPath.read(andReturn().response.contentAsString, path)

        private companion object {
            const val VISITS = "/api/v1/reporting/visits"
            const val REPORTS = "/api/v1/reporting/reports"
            const val PRINT_JOBS = "/api/v1/connect/print-jobs"
            const val BILLS = "/api/v1/billing/bills"
            const val DELIVERY_SETTINGS = "/api/v1/reporting/delivery-settings"
            const val REPORT_SETTINGS = "/api/v1/reporting/report-settings"
            const val LINK_DAYS = 30
            val WAIT: Duration = Duration.ofSeconds(10)
        }
    }

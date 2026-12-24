package com.labos.analytics.internal.web

import com.jayway.jsonpath.JsonPath
import com.labos.platform.IST
import com.labos.platform.StandardRole
import com.labos.test.IntegrationTest
import com.labos.test.ResultsLab
import com.labos.test.TestCatalog
import com.labos.test.TestInstruments
import com.labos.test.TestLabs
import com.labos.test.TestReports
import com.labos.test.TestResults
import com.labos.test.csrfToken
import com.labos.testkit.Verifies
import io.kotest.matchers.comparables.shouldBeBetween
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
import org.springframework.test.web.servlet.put
import org.springframework.test.web.servlet.request.RequestPostProcessor
import tools.jackson.databind.json.JsonMapper
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** The TAT board and basic MIS (ADR-086), read from the views the modules publish. Invented patients and values. */
@IntegrationTest
internal class AnalyticsApiTest
    @Autowired
    constructor(
        private val mvc: MockMvc,
        private val labs: TestLabs,
        private val instruments: TestInstruments,
        private val results: TestResults,
        private val reports: TestReports,
        private val json: JsonMapper,
    ) {
        @Test
        @Verifies("REQ-ANLY-001")
        fun `the board holds each test until it is signed, due by its version's target for its priority, the first due first`() {
            val lab = reports.lab()
            val esr = labs.pricedTest(lab.tenant, "ESR", ESR_PAISE, urgentHours = URGENT_HOURS)
            val bench = labs.staff(lab.tenant, StandardRole.TECHNOLOGIST)
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)

            // Validated: waiting to be signed, until it is.
            val ready = reports.ready(lab, labs.patient(desk))
            board(bench, lab).andExpect {
                status { isOk() }
                jsonPath("$.total") { value(1) }
                jsonPath("$.items[0].stage") { value("to-sign") }
                jsonPath("$.items[0].test.code") { value("CBC") }
            }
            reports.sign(lab, ready.id)
            board(bench, lab).andExpect { jsonPath("$.total") { value(0) } }

            // Urgent: an ESR, whose version has an urgent target, and a CBC, whose version has none.
            val urgentCbc = instruments.acceptedSample(lab.tenant, lab.cbc, priority = "urgent")
            val urgentEsr = instruments.acceptedSample(lab.tenant, esr, priority = "urgent")
            results.await(lab.bench, urgentCbc.sampleId, count = 1)
            results.await(lab.bench, urgentEsr.sampleId, count = 1)

            val body =
                board(bench, lab)
                    .andExpect {
                        jsonPath("$.site.id") { value(lab.tenant.siteId.value.toString()) }
                        jsonPath("$.total") { value(2) }
                        jsonPath("$.breached") { value(0) }
                        jsonPath("$.items[*].sampleId") { value(contains(urgentEsr.sampleId, urgentCbc.sampleId)) }
                        jsonPath("$.items[*].priority") { value(contains("urgent", "urgent")) }
                        jsonPath("$.items[*].stage") { value(contains("in-process", "in-process")) }
                    }.andReturn()
                    .response.contentAsString
            hoursGiven(body, 0) shouldBe URGENT_HOURS.toLong()
            hoursGiven(body, 1) shouldBe TestCatalog.ROUTINE_HOURS.toLong()
            JsonPath.read<Number>(body, "$.items[0].minutesLeft").toLong().shouldBeBetween(URGENT_HOURS * 60L - 5, URGENT_HOURS * 60L)
            JsonPath.read<String>(body, "$.items[0].visitNumber").isNotBlank() shouldBe true
        }

        @Test
        @Verifies("REQ-ANLY-001", "REQ-ORDR-015")
        fun `a cancelled test and one whose sample was rejected leave the board`() {
            val lab = reports.lab()
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val rejected = instruments.acceptedSample(lab.tenant, lab.cbc)
            results.await(lab.bench, rejected.sampleId, count = 1)
            val visit = labs.visit(desk, labs.patient(desk), lab.tenant.siteId, lab.abo)
            val cancelled = instruments.acceptedSampleOf(lab.tenant, visit)
            results.await(lab.bench, cancelled.sampleId, count = 1)
            board(lab.bench, lab).andExpect { jsonPath("$.total") { value(2) } }

            reject(lab.bench, rejected.specimenId)
            labs.cancelTests(desk, visit)
            await().atMost(WAIT).untilAsserted {
                board(lab.bench, lab).andExpect {
                    jsonPath("$.total") { value(0) }
                    jsonPath("$.items.length()") { value(0) }
                }
            }
        }

        @Test
        @Verifies("REQ-ANLY-001")
        fun `only the bench and those over it see the board, of a site they work at`() {
            val lab = reports.lab()
            board(labs.staff(lab.tenant, StandardRole.FRONT_DESK), lab).andExpect { status { isForbidden() } }
            board(labs.staff(lab.tenant, StandardRole.SIGNATORY), lab).andExpect { status { isOk() } }
            mvc.get(BOARD) {
                with(labs.staff(lab.tenant, StandardRole.TECHNOLOGIST))
                param("siteId", UUID.randomUUID().toString())
            }.andExpect { status { isNotFound() } }
        }

        @Test
        @Verifies("REQ-ANLY-002")
        fun `MIS counts a site's visits, money, reports, turnaround and rejections from the modules' own rows`() {
            val lab = reports.lab()
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val admin = labs.staff(lab.tenant, StandardRole.LAB_ADMIN)

            // A CBC validated and signed; a second validated and waiting; a cash payment; a rejected sample.
            val signed = reports.ready(lab, labs.patient(desk))
            reports.sign(lab, signed.id)
            reports.ready(lab, labs.patient(desk))
            val bill = bill(desk, labs.visit(desk, labs.patient(desk), lab.tenant.siteId, lab.abo, priority = "urgent"))
            pay(desk, bill, CASH_PAISE)
            val rejected = instruments.receivedSample(lab.tenant, lab.abo)
            reject(labs.staff(lab.tenant, StandardRole.TECHNOLOGIST), rejected.specimenId)
            // A visit whose every test was cancelled was no work done, so it isn't counted (ADR-151).
            labs.cancelTests(desk, labs.visit(desk, labs.patient(desk), lab.tenant.siteId, lab.abo, priority = "urgent"))

            val body =
                mis(admin, lab, TODAY.minusDays(6), TODAY)
                    .andExpect {
                        status { isOk() }
                        jsonPath("$.from") { value(TODAY.minusDays(6).toString()) }
                        jsonPath("$.registrations.length()") { value(1) }
                        jsonPath("$.registrations[0].day") { value(TODAY.toString()) }
                        jsonPath("$.registrations[0].routine") { value(3) }
                        jsonPath("$.registrations[0].urgent") { value(1) }
                        jsonPath("$.collections[0].method") { value("cash") }
                        jsonPath("$.collections[0].takenPaise") { value(CASH_PAISE) }
                        jsonPath("$.collections[0].refundedPaise") { value(0) }
                        jsonPath("$.pendingReports.awaitingSignature") { value(1) }
                        jsonPath("$.pendingReports.awaitingResults") { value(0) }
                        jsonPath("$.pendingReports.beingAmended") { value(0) }
                        jsonPath("$.turnaround.length()") { value(1) }
                        jsonPath("$.turnaround[0].test.code") { value("CBC") }
                        jsonPath("$.turnaround[0].priority") { value("routine") }
                        jsonPath("$.turnaround[0].authorised") { value(1) }
                        jsonPath("$.turnaround[0].withinTarget") { value(1) }
                        jsonPath("$.patientTurnaround[*].priority") { value(contains("routine", "urgent")) }
                        jsonPath("$.patientTurnaround[0].registered") { value(3) }
                        jsonPath("$.rejections[0].reason") { value("clotted") }
                        jsonPath("$.rejections[0].count") { value(1) }
                        jsonPath("$.criticalCalls.opened") { value(0) }
                        jsonPath("$.qcViolations.raised") { value(0) }
                    }.andReturn()
                    .response.contentAsString
            JsonPath.read<Int>(body, "$.turnaround[0].medianLabMinutes") shouldBe JsonPath.read<Int>(body, "$.turnaround[0].p90LabMinutes")

            // Nothing was registered in a week before.
            mis(admin, lab, TODAY.minusDays(30), TODAY.minusDays(7)).andExpect {
                jsonPath("$.registrations.length()") { value(0) }
                jsonPath("$.turnaround.length()") { value(0) }
                jsonPath("$.pendingReports.awaitingSignature") { value(1) }
            }
        }

        @Test
        @Verifies("REQ-ANLY-002")
        fun `a MIS period is 93 days at most and ends by today, and only the quality manager and the lab admin read it`() {
            val lab = reports.lab()
            val quality = labs.staff(lab.tenant, StandardRole.QUALITY_MANAGER)
            mis(quality, lab, TODAY, TODAY.minusDays(1)).andExpect {
                status { isBadRequest() }
                jsonPath("$.code") { value("ANALYTICS_PERIOD_INVALID") }
                jsonPath("$.errors[*].code") { value(contains("Order")) }
            }
            mis(quality, lab, TODAY, TODAY.plusDays(1)).andExpect { jsonPath("$.errors[*].code") { value(contains("Future")) } }
            mis(quality, lab, TODAY.minusDays(93), TODAY).andExpect { jsonPath("$.errors[*].field") { value(contains("from")) } }
            mis(quality, lab, TODAY.minusDays(92), TODAY).andExpect { status { isOk() } }
            mis(labs.staff(lab.tenant, StandardRole.TECHNOLOGIST), lab, TODAY, TODAY).andExpect { status { isForbidden() } }
            mis(labs.staff(lab.tenant, StandardRole.SIGNATORY), lab, TODAY, TODAY).andExpect { status { isForbidden() } }
        }

        private fun board(
            staff: RequestPostProcessor,
            lab: ResultsLab,
        ): ResultActionsDsl =
            mvc.get(BOARD) {
                with(staff)
                param("siteId", lab.tenant.siteId.value.toString())
            }

        private fun mis(
            staff: RequestPostProcessor,
            lab: ResultsLab,
            from: LocalDate,
            until: LocalDate,
        ): ResultActionsDsl =
            mvc.get(MIS) {
                with(staff)
                param("siteId", lab.tenant.siteId.value.toString())
                param("from", from.toString())
                param("until", until.toString())
            }

        /** The hours item [index] of a board's [body] has, from its receipt to when it is due. */
        private fun hoursGiven(
            body: String,
            index: Int,
        ): Long =
            Duration
                .between(
                    Instant.parse(JsonPath.read(body, "$.items[$index].receivedAt")),
                    Instant.parse(JsonPath.read(body, "$.items[$index].dueAt")),
                ).toHours()

        private fun bill(
            desk: RequestPostProcessor,
            visit: UUID,
        ): UUID {
            val body =
                mvc
                    .post("/api/v1/billing/bills") {
                        with(desk)
                        with(csrfToken())
                        header("Idempotency-Key", UUID.randomUUID())
                        contentType = MediaType.APPLICATION_JSON
                        content = json.writeValueAsString(mapOf("visitId" to visit))
                    }.andExpect { status { isCreated() } }
                    .andReturn()
                    .response.contentAsString
            return UUID.fromString(JsonPath.read(body, "$.id"))
        }

        private fun pay(
            desk: RequestPostProcessor,
            bill: UUID,
            amountPaise: Long,
        ) {
            mvc
                .post("/api/v1/billing/bills/$bill/payments") {
                    with(desk)
                    with(csrfToken())
                    header("Idempotency-Key", UUID.randomUUID())
                    contentType = MediaType.APPLICATION_JSON
                    content = json.writeValueAsString(mapOf("method" to "cash", "amountPaise" to amountPaise))
                }.andExpect { status { isCreated() } }
        }

        private fun reject(
            bench: RequestPostProcessor,
            specimen: UUID,
        ) {
            mvc
                .put("/api/v1/specimen/specimens/$specimen/rejection") {
                    with(bench)
                    with(csrfToken())
                    contentType = MediaType.APPLICATION_JSON
                    content = json.writeValueAsString(mapOf("reason" to "clotted"))
                }.andExpect { status { isOk() } }
        }

        private companion object {
            val WAIT: Duration = Duration.ofSeconds(10)
            const val BOARD = "/api/v1/analytics/tat-board"
            const val MIS = "/api/v1/analytics/mis"
            const val ESR_PAISE = 12_000L
            const val CASH_PAISE = 10_000L
            const val URGENT_HOURS = 2
            val TODAY: LocalDate = LocalDate.now(IST)
        }
    }

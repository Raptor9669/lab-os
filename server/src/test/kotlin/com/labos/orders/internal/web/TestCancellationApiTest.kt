package com.labos.orders.internal.web

import com.jayway.jsonpath.JsonPath
import com.labos.platform.StandardRole
import com.labos.test.IntegrationTest
import com.labos.test.TestLabs
import com.labos.test.TestReports
import com.labos.test.TestResults
import com.labos.test.TestResults.Companion.TEST_RESULTS
import com.labos.test.csrfToken
import com.labos.testkit.Verifies
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.shouldBe
import org.awaitility.Awaitility.await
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
import java.util.UUID

/** Cancelling a visit's tests (ADR-100), and what results, reporting and billing then do. Invented visits. */
@IntegrationTest
@Verifies("REQ-ORDR-015")
internal class TestCancellationApiTest
    @Autowired
    constructor(
        private val mvc: MockMvc,
        private val labs: TestLabs,
        private val results: TestResults,
        private val reports: TestReports,
        private val json: JsonMapper,
    ) {
        @Test
        fun `the desk cancels a test with a reason, once, and a bill made afterwards leaves it out`() {
            val lab = labs.withPricedTests()
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val visit = labs.visit(desk, labs.patient(desk), lab.tenant.siteId, lab.cbc, lab.abo)
            val (cbc, abo) = items(desk, visit)

            cancel(labs.staff(lab.tenant, StandardRole.TECHNOLOGIST), visit, listOf(cbc), "No").andExpect { status { isForbidden() } }
            cancel(desk, visit, emptyList(), "No").andExpect { status { isBadRequest() } }
            cancel(desk, visit, listOf(UUID.randomUUID()), " ").andExpect {
                status { isBadRequest() }
                jsonPath("$.code") { value("ORDERS_CANCELLATION_INVALID") }
                jsonPath("$.errors[?(@.field == 'reason')].code") { value("Required") }
                jsonPath("$.errors[?(@.field == 'orderItemIds')].code") { value("Unknown") }
            }
            cancel(desk, visit, listOf(cbc, cbc), "No").andExpect { jsonPath("$.errors[0].code") { value("Duplicate") } }

            val key = UUID.randomUUID()
            cancel(desk, visit, listOf(cbc), " The patient left before the sample was taken ", key).andExpect {
                status { isCreated() }
                jsonPath("$.items[0].status") { value("cancelled") }
                jsonPath("$.items[0].cancelReason") { value("The patient left before the sample was taken") }
                jsonPath("$.items[1].status") { value("ordered") }
                jsonPath("$.items[1].cancelReason") { doesNotExist() }
            }
            cancel(desk, visit, listOf(cbc), " The patient left before the sample was taken ", key).andExpect {
                status { isCreated() }
                header { string("Idempotent-Replayed", "true") }
            }
            cancel(desk, visit, listOf(cbc, abo), "Again").andExpect {
                status { isUnprocessableContent() }
                jsonPath("$.code") { value("ORDERS_TEST_NOT_CANCELLABLE") }
            }
            labs.itemStatuses(desk, visit) shouldBe listOf("cancelled", "ordered")
            labs.audited(lab.tenant, "orders").count { it == "orders.visit.test-cancelled" } shouldBe 1

            mvc.post(BILLS) { send(desk, mapOf("visitId" to visit)) }.andExpect {
                status { isCreated() }
                jsonPath("$.totalPaise") { value(TestLabs.ABO_PAISE) }
            }
        }

        @Test
        fun `a resulted test is cancelled only with approval, leaves the bench, and its report goes on without it`() {
            val lab = reports.lab()
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val admin = labs.staff(lab.tenant, StandardRole.LAB_ADMIN)
            val draft = reports.draft(lab, labs.patient(desk))
            val visit = visitOf(admin, draft.id)
            val (cbc, abo) = items(desk, visit)
            results.enter(lab.bench, draft.abo, "ABO", version = 1, value = "B Positive").andExpect { status { isOk() } }
            labs.itemStatuses(desk, visit) shouldBe listOf("technically_validated", "resulted")

            // A test with all its values needs approval: the lab admin or a signatory, never the desk alone.
            cancel(desk, visit, listOf(abo), "The doctor withdrew the test").andExpect {
                status { isForbidden() }
                jsonPath("$.code") { value("PLATFORM_PERMISSION_DENIED") }
            }
            cancel(admin, visit, listOf(abo), "The doctor withdrew the test").andExpect { status { isCreated() } }

            // Its result is cancelled, leaves the worklist and never changes again.
            await().atMost(WAIT).until { status(lab.bench, draft.abo) == "cancelled" }
            worklist(lab.bench) shouldNotContain draft.abo.toString()
            val version = JsonPath.read<Int>(details(lab.bench, draft.abo), "$.version")
            results.enter(lab.bench, draft.abo, "ABO", version = version, value = "O Positive", reason = "Typed again").andExpect {
                status { isUnprocessableContent() }
                jsonPath("$.code") { value("RESULTS_TEST_CANCELLED") }
            }
            results.validate(lab.bench, draft.abo, version = version).andExpect { jsonPath("$.code") { value("RESULTS_TEST_CANCELLED") } }
            labs.audited(lab.tenant, "results") shouldContain "results.test-result.cancelled"

            // The report waited only on the cancelled test, so it is ready, and signs without it.
            reports.awaitReady(lab).id shouldBe draft.id
            reports.sign(lab, draft.id)
            labs.itemStatuses(desk, visit) shouldBe listOf("authorised", "cancelled")
            // A test on a signed report is never cancelled: the report is amended, and even then the test stays.
            cancel(admin, visit, listOf(cbc), "Too late").andExpect { jsonPath("$.code") { value("ORDERS_TEST_NOT_CANCELLABLE") } }
            val signatory = labs.staff(lab.tenant, StandardRole.SIGNATORY)
            val signed = mvc.get("$REPORTS/${draft.id}") { with(signatory) }.andReturn().response.contentAsString
            val reported = JsonPath.read<List<String>>(signed, "$.tests[*].testResultId")
            val amendment = mapOf("reason" to "A value was wrong", "testResultIds" to reported)
            mvc.post("$REPORTS/${draft.id}/amendment") { send(signatory, amendment) }.andExpect { status { isOk() } }
            labs.itemStatuses(desk, visit) shouldBe listOf("resulted", "cancelled")
            cancel(admin, visit, listOf(cbc), "Too late").andExpect { jsonPath("$.code") { value("ORDERS_TEST_NOT_CANCELLABLE") } }
            mvc.get("$VISITS/$visit") { with(desk) }.andExpect { jsonPath("$.items[0].cancellable") { value(false) } }
        }

        @Test
        fun `cancelling a visit's bill cancels its tests, with the refund's reason`() {
            val lab = labs.withPricedTests()
            val admin = labs.staff(lab.tenant, StandardRole.LAB_ADMIN)
            val visit = labs.visit(admin, labs.patient(admin), lab.tenant.siteId, lab.cbc, lab.abo)
            val bill =
                JsonPath.read<String>(
                    mvc
                        .post(BILLS) { send(admin, mapOf("visitId" to visit)) }
                        .andExpect { status { isCreated() } }
                        .andReturn()
                        .response.contentAsString,
                    "$.id",
                )

            mvc.post(REFUNDS) { send(admin, mapOf("billId" to bill, "kind" to "cancellation", "reason" to "The visit was called off")) }
                .andExpect {
                    status { isCreated() }
                    jsonPath("$.status") { value("issued") }
                }

            labs.itemStatuses(admin, visit) shouldBe listOf("cancelled", "cancelled")
            mvc.get("$VISITS/$visit") { with(admin) }.andExpect {
                jsonPath("$.items[0].cancelReason") { value("The visit was called off") }
            }
        }

        private fun cancel(
            staff: RequestPostProcessor,
            visit: UUID,
            items: List<UUID>,
            reason: String,
            key: UUID = UUID.randomUUID(),
        ): ResultActionsDsl =
            mvc.post("$VISITS/$visit/test-cancellations") { send(staff, mapOf("orderItemIds" to items, "reason" to reason), key) }

        /** The IDs of [visit]'s items, in the order the desk ordered its tests. */
        private fun items(
            staff: RequestPostProcessor,
            visit: UUID,
        ): List<UUID> =
            JsonPath
                .read<List<String>>(mvc.get("$VISITS/$visit") { with(staff) }.andReturn().response.contentAsString, "$.items[*].id")
                .map(UUID::fromString)

        private fun visitOf(
            staff: RequestPostProcessor,
            report: UUID,
        ): UUID {
            val body = mvc.get("$REPORTS/$report") { with(staff) }.andReturn().response.contentAsString
            return UUID.fromString(JsonPath.read(body, "$.visitId"))
        }

        private fun details(
            staff: RequestPostProcessor,
            test: UUID,
        ): String = mvc.get("$TEST_RESULTS/$test") { with(staff) }.andReturn().response.contentAsString

        private fun status(
            staff: RequestPostProcessor,
            test: UUID,
        ): String = JsonPath.read(details(staff, test), "$.status")

        /** The IDs of the test results on [staff]'s worklist. */
        private fun worklist(staff: RequestPostProcessor): List<String> =
            JsonPath.read(mvc.get(TEST_RESULTS) { with(staff) }.andReturn().response.contentAsString, "$.items[*].id")

        private fun org.springframework.test.web.servlet.MockHttpServletRequestDsl.send(
            staff: RequestPostProcessor,
            body: Any,
            key: UUID = UUID.randomUUID(),
        ) {
            with(staff)
            with(csrfToken())
            header("Idempotency-Key", key)
            contentType = MediaType.APPLICATION_JSON
            content = json.writeValueAsString(body)
        }

        private companion object {
            const val VISITS = "/api/v1/orders/visits"
            const val REPORTS = "/api/v1/reporting/reports"
            const val BILLS = "/api/v1/billing/bills"
            const val REFUNDS = "/api/v1/billing/refunds"
            val WAIT: Duration = Duration.ofSeconds(10)
        }
    }

package com.labos.results.internal.web

import com.jayway.jsonpath.JsonPath
import com.labos.billing.BillStanding
import com.labos.billing.VisitDues
import com.labos.orders.VisitId
import com.labos.platform.Paise
import com.labos.platform.StandardRole
import com.labos.platform.TenantContext
import com.labos.test.AcceptedTube
import com.labos.test.IntegrationTest
import com.labos.test.ResultsLab
import com.labos.test.TestCatalog
import com.labos.test.TestDatabase
import com.labos.test.TestInstruments
import com.labos.test.TestLabs
import com.labos.test.TestReports
import com.labos.test.TestResults
import com.labos.test.TestTenant
import com.labos.test.csrfToken
import com.labos.testkit.Verifies
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainAll
import io.kotest.matchers.collections.shouldContainExactly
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
import org.springframework.transaction.support.TransactionTemplate
import java.time.Duration
import java.util.UUID

/**
 * Reflex tests (ADR-112): an abnormal value proposes another test, which a signatory adds to the visit
 * and its sample, or declines. Placeholder rules and ranges, invented patients: not clinical content.
 */
@IntegrationTest
internal class ReflexApiTest
    @Autowired
    constructor(
        private val mvc: MockMvc,
        private val labs: TestLabs,
        private val instruments: TestInstruments,
        private val results: TestResults,
        private val reports: TestReports,
        private val dues: VisitDues,
        private val transactions: TransactionTemplate,
    ) {
        @Test
        @Verifies("REQ-RSLT-027", "REQ-RSLT-028", "REQ-ORDR-019", "REQ-SPEC-019", "REQ-BILL-017")
        fun `an abnormal value proposes the rule's test, and approving it adds the test to the visit, the sample and a bill of its own`() {
            val lab = reflexLab()
            val tube = instruments.acceptedSample(lab.tenant, lab.first)
            instruments.awaitAccepted(tube)
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val visit = lab.validated(tube, "18.0")
            bill(desk, visit).andExpect {
                status { isCreated() }
                jsonPath("$.supplementary") { doesNotExist() }
            }
            bill(desk, visit).andExpect {
                status { isUnprocessableContent() }
                jsonPath("$.code") { value("BILLING_VISIT_BILLED") }
            }

            val waiting = waiting(lab.signatory)
            JsonPath.read<List<String>>(waiting, "$.items[*].test.code") shouldContainExactly listOf("NEXT")
            JsonPath.read<String>(waiting, "$.items[0].source.testCode") shouldBe "FIRST"
            JsonPath.read<String>(waiting, "$.items[0].value.reportedValue") shouldBe "18.0"
            JsonPath.read<String>(waiting, "$.items[0].value.flag") shouldBe "high"
            JsonPath.read<String>(waiting, "$.items[0].ruleSource") shouldBe "Placeholder"
            val reflex = JsonPath.read<String>(waiting, "$.items[0].id")
            approve(lab.bench, reflex).andExpect { status { isForbidden() } }

            approve(lab.signatory, reflex).andExpect {
                status { isOk() }
                header { string("ETag", "\"2\"") }
                jsonPath("$.status") { value("approved") }
                jsonPath("$.orderItemId") { exists() }
            }
            approve(lab.signatory, reflex).andExpect { status { isPreconditionFailed() } }
            approve(lab.signatory, reflex, version = 2).andExpect {
                status { isUnprocessableContent() }
                jsonPath("$.code") { value("RESULTS_REFLEX_DECIDED") }
            }

            JsonPath.read<List<Any>>(waiting(lab.signatory), "$.items") shouldBe emptyList()
            labs.itemStatuses(desk, visit) shouldContainExactly listOf("technically_validated", "in_process")
            // A report held for dues waits for the added test's bill too (ADR-072).
            lab.standing(visit) shouldBe BillStanding.NotBilled
            // The bench has the test on the same sample, and so has the analyzers' order cache.
            results.await(lab.bench, tube.sampleId, count = 1).keys shouldContainExactly setOf("NEXT")
            await().atMost(WAIT).until { cachedTests(tube) == 2 }
            bill(desk, visit).andExpect {
                status { isCreated() }
                jsonPath("$.supplementary") { value(true) }
                jsonPath("$.lines.length()") { value(1) }
                jsonPath("$.lines[0].testCode") { value("NEXT") }
                jsonPath("$.totalPaise") { value(NEXT_PAISE) }
            }
            mvc.get("$BILLS?visitId=$visit") { with(desk) }.andExpect { jsonPath("$.items.length()") { value(2) } }
            lab.standing(visit) shouldBe BillStanding.Billed(Paise(FIRST_PAISE + NEXT_PAISE))
            labs.audited(lab.tenant, "results.reflex-order") shouldContainExactly
                listOf("results.reflex-order.proposed", "results.reflex-order.approved")
            labs.audited(lab.tenant, "orders.visit") shouldContain "orders.visit.test-added"
            labs.audited(lab.tenant, "specimen.sample") shouldContain "specimen.sample.test-added"
        }

        @Test
        @Verifies("REQ-RSLT-027")
        fun `a normal value proposes nothing, and nor does an abnormal one when the visit has the test already`() {
            val lab = reflexLab()
            lab.validated(instruments.acceptedSample(lab.tenant, lab.first), "13.0")
            val both = instruments.acceptedSample(lab.tenant, lab.first, lab.next)
            val first = results.await(lab.bench, both.sampleId, count = 2).getValue("FIRST")
            results.enter(lab.bench, first, "HB", version = 1, value = "18.0").andExpect { status { isOk() } }
            results.validate(lab.bench, first, version = 2).andExpect { status { isOk() } }

            JsonPath.read<List<Any>>(waiting(lab.signatory), "$.items") shouldBe emptyList()
        }

        @Test
        @Verifies("REQ-RSLT-027", "REQ-RSLT-028")
        fun `declining needs a reason, and a value sent back to the bench takes its proposal back`() {
            val lab = reflexLab()
            lab.validated(instruments.acceptedSample(lab.tenant, lab.first), "18.0")
            val report = reports.awaitReady(ResultsLab(lab.tenant, lab.first, lab.next, lab.bench))
            val reflex = JsonPath.read<String>(waiting(lab.signatory), "$.items[0].id")
            decline(lab.signatory, reflex, " ").andExpect {
                status { isBadRequest() }
                jsonPath("$.code") { value("RESULTS_REFLEX_DECISION_INVALID") }
                jsonPath("$.errors[0].field") { value("note") }
            }

            val result = JsonPath.read<String>(waiting(lab.signatory), "$.items[0].source.id")
            mvc
                .post("/api/v1/reporting/reports/${report.id}/test-returns") {
                    with(lab.signatory)
                    with(csrfToken())
                    header("Idempotency-Key", UUID.randomUUID())
                    contentType = MediaType.APPLICATION_JSON
                    content = """{"testResultIds": ["$result"], "reason": "Check the sample"}"""
                }.andExpect { status { is2xxSuccessful() } }
            JsonPath.read<List<Any>>(waiting(lab.signatory), "$.items") shouldBe emptyList()

            results.validate(lab.bench, UUID.fromString(result), version = 4).andExpect { status { isOk() } }
            val again = JsonPath.read<String>(waiting(lab.signatory), "$.items[0].id")
            decline(lab.signatory, again, " Tested last week ").andExpect {
                status { isOk() }
                jsonPath("$.status") { value("declined") }
                jsonPath("$.note") { value("Tested last week") }
            }
            JsonPath.read<List<Any>>(waiting(lab.signatory), "$.items") shouldBe emptyList()
            labs.audited(lab.tenant, "results.reflex-order") shouldContainAll
                listOf("results.reflex-order.withdrawn", "results.reflex-order.declined")
        }

        @Test
        @Verifies("REQ-RSLT-028", "REQ-SPEC-019")
        fun `a test is added only within its own stability limits, in its own tube, and nothing is ordered otherwise`() {
            listOf(
                reflexLab(stability = null) to "SPECIMEN_NO_STABILITY_LIMITS",
                reflexLab(tube = "serum") to "SPECIMEN_NO_SAMPLE_FOR_TEST",
                reflexLab() to "SPECIMEN_PAST_STABILITY",
            ).forEach { (lab, refusal) ->
                val tube = instruments.acceptedSample(lab.tenant, lab.first)
                val visit = lab.validated(tube, "11.0")
                if (refusal == "SPECIMEN_PAST_STABILITY") age(tube, hours = STABLE_HOURS + 1)

                approve(lab.signatory, JsonPath.read(waiting(lab.signatory), "$.items[0].id")).andExpect {
                    status { isUnprocessableContent() }
                    jsonPath("$.code") { value(refusal) }
                }
                labs.itemStatuses(lab.signatory, visit) shouldContainExactly listOf("technically_validated")
            }
        }

        @Test
        @Verifies("REQ-RSLT-028", "REQ-ORDR-019")
        fun `once every test of the visit is on a signed report, a reflex test waits for an amendment`() {
            val lab = reflexLab()
            val shared = ResultsLab(lab.tenant, lab.first, lab.next, lab.bench)
            val visit = lab.validated(instruments.acceptedSample(lab.tenant, lab.first), "18.0")
            TestDatabase.ownerConnection().use { connection ->
                connection.prepareStatement("update orders.order_item set status = 'authorised' where visit_id = ?").use {
                    it.setObject(1, visit)
                    it.executeUpdate() shouldBe 1
                }
            }
            reports.awaitReady(shared).visitId shouldBe visit

            approve(lab.signatory, JsonPath.read(waiting(lab.signatory), "$.items[0].id")).andExpect {
                status { isUnprocessableContent() }
                jsonPath("$.code") { value("ORDERS_REPORT_SIGNED") }
            }
        }

        private fun reflexLab(
            tube: String = "edta",
            stability: Map<String, Any>? = mapOf("roomHours" to STABLE_HOURS, "source" to "Placeholder"),
        ): ReflexLab {
            val tenant = labs.tenants.create()
            val next = labs.pricedTest(tenant, "NEXT", NEXT_PAISE, tube = tube, stability = stability)
            val rule = mapOf("testId" to next, "whenAbnormal" to true, "source" to "Placeholder")
            val first =
                labs.pricedTest(
                    tenant,
                    "FIRST",
                    FIRST_PAISE,
                    parameters = listOf(TestCatalog.HAEMOGLOBIN + mapOf("reflexes" to listOf(rule))),
                )
            return ReflexLab(
                tenant,
                first,
                next,
                labs.staff(tenant, StandardRole.TECHNOLOGIST),
                labs.staff(tenant, StandardRole.SIGNATORY),
            )
        }

        /** How [visit] stands with billing, read in a transaction as its callers do: row-level security needs one. */
        private fun ReflexLab.standing(visit: UUID): BillStanding =
            TenantContext.runAs(tenant.tenantId) { checkNotNull(transactions.execute { dues.standing(VisitId(visit)) }) }

        /** Validates the lab's first test on [tube] with haemoglobin at [value], and gives its visit. */
        private fun ReflexLab.validated(
            tube: AcceptedTube,
            value: String,
        ): UUID {
            val id = results.await(bench, tube.sampleId, count = 1).getValue("FIRST")
            results.enter(bench, id, "HB", version = 1, value = value).andExpect { status { isOk() } }
            val body = results.validate(bench, id, version = 2).andExpect { status { isOk() } }.andReturn().response.contentAsString
            return UUID.fromString(JsonPath.read(body, "$.visitId"))
        }

        private fun waiting(staff: RequestPostProcessor): String =
            mvc.get(REFLEXES) { with(staff) }.andExpect { status { isOk() } }.andReturn().response.contentAsString

        private fun approve(
            staff: RequestPostProcessor,
            reflex: String,
            version: Int = 1,
        ): ResultActionsDsl =
            mvc.post("$REFLEXES/$reflex/approval") {
                with(staff)
                with(csrfToken())
                header("If-Match", "\"$version\"")
            }

        private fun decline(
            staff: RequestPostProcessor,
            reflex: String,
            note: String,
        ): ResultActionsDsl =
            mvc.post("$REFLEXES/$reflex/decline") {
                with(staff)
                with(csrfToken())
                header("If-Match", "\"1\"")
                contentType = MediaType.APPLICATION_JSON
                content = """{"note": "$note"}"""
            }

        private fun bill(
            desk: RequestPostProcessor,
            visit: UUID,
        ): ResultActionsDsl =
            mvc.post(BILLS) {
                with(desk)
                with(csrfToken())
                header("Idempotency-Key", UUID.randomUUID())
                contentType = MediaType.APPLICATION_JSON
                content = """{"visitId": "$visit"}"""
            }

        /** Makes [tube] as if it was labelled and collected [hours] earlier: its steps never change otherwise. */
        private fun age(
            tube: AcceptedTube,
            hours: Int,
        ) = TestDatabase.ownerConnection().use { connection ->
            connection.autoCommit = false
            connection.createStatement().use { statement ->
                statement.execute("alter table specimen.specimen disable trigger specimen_steps_never_change")
                statement.executeUpdate(
                    "update specimen.specimen set labelled_at = labelled_at - interval '$hours hours', " +
                        "collected_at = collected_at - interval '$hours hours' where id = '${tube.specimenId}'",
                ) shouldBe 1
                statement.execute("alter table specimen.specimen enable trigger specimen_steps_never_change")
            }
            connection.commit()
        }

        private fun cachedTests(tube: AcceptedTube): Int =
            TestDatabase.ownerConnection().use { connection ->
                connection.prepareStatement("select count(*) from instruments.accepted_test where specimen_id = ?").use { statement ->
                    statement.setObject(1, tube.specimenId)
                    statement.executeQuery().use {
                        it.next()
                        it.getInt(1)
                    }
                }
            }

        private data class ReflexLab(
            val tenant: TestTenant,
            val first: UUID,
            val next: UUID,
            val bench: RequestPostProcessor,
            val signatory: RequestPostProcessor,
        )

        private companion object {
            const val REFLEXES = "/api/v1/results/reflex-orders"
            const val BILLS = "/api/v1/billing/bills"
            const val FIRST_PAISE = 30_000L
            const val NEXT_PAISE = 40_000L
            const val STABLE_HOURS = 24
            val WAIT: Duration = Duration.ofSeconds(10)
        }
    }

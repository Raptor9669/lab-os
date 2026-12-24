package com.labos.platform.internal.retention

import com.labos.platform.AuditLog
import com.labos.platform.FileKind
import com.labos.platform.FileStore
import com.labos.platform.HeldPatients
import com.labos.platform.KeptReports
import com.labos.platform.RetentionEntry
import com.labos.platform.RetentionSchedule
import com.labos.platform.RetentionSource
import com.labos.platform.StandardRole
import com.labos.platform.StoredFile
import com.labos.platform.internal.app.LegalHoldForm
import com.labos.platform.internal.app.LegalHolds
import com.labos.platform.internal.db.LegalHoldRepository
import com.labos.platform.internal.db.RetentionRunRepository
import com.labos.test.IntegrationTest
import com.labos.test.ResultsLab
import com.labos.test.TestDatabase
import com.labos.test.TestLabs
import com.labos.test.TestReports
import com.labos.test.TestTenant
import com.labos.test.asAdmin
import com.labos.test.asSystem
import com.labos.test.csrfToken
import com.labos.testkit.Verifies
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldContainAll
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.transaction.PlatformTransactionManager
import java.nio.file.NoSuchFileException
import java.sql.SQLException
import java.time.Clock
import java.util.UUID

/**
 * The retention engine (ADR-115) over every module's real records, aged past their period by the
 * database's owner. Invented patients and values: not a medical report.
 */
@IntegrationTest
internal class RetentionEngineTest
    @Autowired
    constructor(
        private val mvc: MockMvc,
        private val labs: TestLabs,
        private val reports: TestReports,
        private val holds: LegalHolds,
        private val engine: RetentionEngine,
        private val sources: List<RetentionSource>,
        private val schedule: RetentionSchedule,
        private val holdRepository: LegalHoldRepository,
        private val runs: RetentionRunRepository,
        private val patients: HeldPatients,
        private val keptReports: KeptReports,
        private val files: FileStore,
        private val auditLog: AuditLog,
        private val clock: Clock,
        private val transactionManager: PlatformTransactionManager,
    ) {
        @Test
        @Verifies("REQ-PLAT-026", "REQ-PLAT-027")
        fun `records past their period go with all their parts and files, evidence after its report, and a hold keeps them`() {
            val lab = reports.lab()
            val scene = signedReport(lab)
            age(lab.tenant)

            // As deployed, a run only counts.
            val counted = lab.tenant.asSystem { engine.run() }
            counted.deleting shouldBe false
            counted.of("reporting.reports") shouldBe RetentionRun.Kind("reporting.reports", "reports", false, 1, 0, 0)
            rows(lab.tenant, "reporting.report") shouldBe 1

            // Turned on, an entry counsel hasn't confirmed is still only counted.
            lab.tenant.asSystem { deleting(schedule, batchSize = 1).run() }.kinds.sumOf { it.deleted } shouldBe 0

            val hold = lab.tenant.asAdmin { holds.place(LegalHoldForm(scene.patient, null, "Court notice", "MLC-12")) }
            lab.tenant.asSystem { deleting(confirmed, batchSize = 1).run() }.let { run ->
                run.of("reporting.reports").held shouldBe 1
                run.of("reporting.reports").deleted shouldBe 0
                run.of("billing.bills").held shouldBe 1
            }
            rows(lab.tenant, "reporting.report") shouldBe 1

            lab.tenant.asAdmin { holds.release(hold.hold.id, "The case ended") }
            val first = lab.tenant.asSystem { deleting(confirmed, batchSize = 1).run() }
            first.of("reporting.reports").deleted shouldBe 1
            // The prescription's kind runs before the report's, so it waits for the next night.
            first.of("orders.prescriptions").pastPeriod shouldBe 0
            first.of("results.test-results").deleted shouldBe 1
            first.of("billing.bills").deleted shouldBe 1
            lab.tenant.asSystem { deleting(confirmed, batchSize = 1).run() }.of("orders.prescriptions").deleted shouldBe 1

            DELETED_TABLES.forEach { rows(lab.tenant, it) shouldBe 0 }
            lab.tenant.asSystem { scene.files.forEach { shouldThrow<NoSuchFileException> { files.read(it) } } }
            labs.audited(lab.tenant, "platform.retention") shouldContainAll listOf("platform.retention.deleted")
        }

        @Test
        @Verifies("REQ-PLAT-026")
        fun `a record within its period, or a bill with money due, stays`() {
            val lab = reports.lab()
            signedReport(lab)
            lab.tenant.asSystem { deleting(confirmed).run() }.kinds.sumOf { it.pastPeriod } shouldBe 0

            age(lab.tenant, settled = false)
            lab.tenant.asSystem { deleting(confirmed).run() }.of("billing.bills").pastPeriod shouldBe 0
            rows(lab.tenant, "billing.bill") shouldBe 1
        }

        @Test
        @Verifies("REQ-PLAT-026", "REQ-BILL-024")
        fun `an advance kept from a cancelled bill outlives the bill, and still opens`() {
            val lab = reports.lab()
            val scene = signedReport(lab)
            age(lab.tenant)
            val tenant = lab.tenant.tenantId.value
            TestDatabase.executeAsOwner(
                """
                insert into billing.advance
                  (id, tenant_id, site_id, number, financial_year, patient_id, patient_number, patient_name, method, amount_paise,
                   received_at, from_bill_id)
                select gen_random_uuid(), '$tenant', site_id, 'FIX/2627/A00001', 2026, patient_id, patient_number, patient_name, 'moved', 100,
                       now(), id
                  from billing.bill where tenant_id = '$tenant'
                """.trimIndent(),
            )

            lab.tenant.asSystem { deleting(confirmed).run() }.of("billing.bills").deleted shouldBe 1

            mvc
                .get("/api/v1/billing/advances?patientId=${scene.patient}") { with(labs.staff(lab.tenant, StandardRole.LAB_ADMIN)) }
                .andExpect {
                    status { isOk() }
                    jsonPath("$.items[0].method") { value("moved") }
                    jsonPath("$.items[0].fromBill") { doesNotExist() }
                }
        }

        @Test
        @Verifies("REQ-PLAT-026", "REQ-BILL-020")
        fun `a bill a payer's receipt covers stays, since the receipt's money is the sum of its bills'`() {
            val lab = reports.lab()
            signedReport(lab)
            age(lab.tenant)
            TestDatabase.executeAsOwner(
                """
                with receipt as (
                  insert into billing.payer_receipt
                    (id, tenant_id, payer_name, method, reference, dated_on, money_paise, tax_paise, status,
                     recorded_at, recorded_by, settled_at, settled_by)
                  values (gen_random_uuid(), '${lab.tenant.tenantId.value}', 'Acme Steel Limited', 'bank-transfer', 'TESTN52026122201',
                          current_date, 100, 0, 'recorded', now(), gen_random_uuid(), now(), gen_random_uuid())
                  returning id, tenant_id
                )
                insert into billing.payer_receipt_line (tenant_id, payer_receipt_id, bill_id, amount_paise, tax_paise)
                select receipt.tenant_id, receipt.id, bill.id, 100, 0
                  from receipt join billing.bill on bill.tenant_id = receipt.tenant_id
                """.trimIndent(),
            )
            lab.tenant.asSystem { deleting(confirmed).run() }.of("billing.bills").pastPeriod shouldBe 0
            rows(lab.tenant, "billing.bill") shouldBe 1
        }

        @Test
        @Verifies("REQ-PLAT-027")
        fun `a hold on a patient keeps the records merged with theirs, and one on a kind keeps every record of it`() {
            val lab = reports.lab()
            val scene = signedReport(lab)
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val kept = labs.patient(desk)
            labs.merge(labs.staff(lab.tenant, StandardRole.LAB_ADMIN), kept = kept, merged = scene.patient)
            age(lab.tenant)

            lab.tenant.asAdmin { holds.place(LegalHoldForm(kept, null, "Court notice", null)) }
            lab.tenant.asSystem { deleting(confirmed).run() }.of("reporting.reports").held shouldBe 1

            val other = reports.lab()
            signedReport(other)
            age(other.tenant)
            other.tenant.asAdmin { holds.place(LegalHoldForm(null, "reports", "Authority's order", null)) }
            other.tenant.asSystem { deleting(confirmed).run() }.let { run ->
                run.of("reporting.reports").held shouldBe 1
                run.of("results.test-results").pastPeriod shouldBe 0
                run.of("billing.bills").deleted shouldBe 1
            }
        }

        @Test
        @Verifies("REQ-PLAT-009", "REQ-PLAT-026")
        fun `the application deletes no record without taking the retention engine's role`() {
            val tables = listOf("reporting.report", "results.test_result", "orders.prescription", "billing.bill", "statutory.waste_bag")
            TestDatabase.appConnection().use { connection ->
                connection.createStatement().use { statement ->
                    tables.forEach {
                        shouldThrow<SQLException> { statement.execute("delete from $it") }.message shouldContain "permission denied"
                    }
                    // Even under the role, no lab set means no rows.
                    connection.autoCommit = false
                    statement.execute("set local role labos_retention")
                    statement.executeUpdate("delete from reporting.report") shouldBe 0
                    connection.rollback()
                }
            }
        }

        private data class Scene(
            val patient: UUID,
            val files: List<StoredFile>,
        )

        /** A signed report with its results, a prescription, a bill, and a bag of waste handed over. */
        private fun signedReport(lab: ResultsLab): Scene {
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val patient = labs.patient(desk)
            val report = reports.ready(lab, patient)
            reports.sign(lab, report.id)
            mvc
                .post("/api/v1/billing/bills") {
                    with(desk)
                    with(csrfToken())
                    header("Idempotency-Key", UUID.randomUUID())
                    contentType = MediaType.APPLICATION_JSON
                    content = """{"visitId":"${report.visitId}"}"""
                }.andExpect { status { isCreated() } }
            val prescription =
                lab.tenant.asSystem {
                    files.store(FileKind("prescriptions"), "${UUID.randomUUID()}.pdf", "%PDF invented".toByteArray(), clock.instant())
                }
            val tenant = lab.tenant.tenantId.value
            TestDatabase.executeAsOwner(
                """
                insert into orders.prescription (id, tenant_id, visit_id, file_key, content_type, size_bytes, sha256, attached_at)
                values (gen_random_uuid(), '$tenant', '${report.visitId}', '${prescription.key}', 'application/pdf', 13,
                        sha256('invented'), now());
                with handover as (
                  insert into statutory.waste_handover
                    (id, tenant_id, site_id, facility, vehicle_number, collector_name, handed_over_at, handed_over_by)
                  values (gen_random_uuid(), '$tenant', '${lab.tenant.siteId.value}', 'Fixture Facility', 'HR55AB1234',
                          'Fixture Driver', now(), gen_random_uuid())
                  returning id
                )
                insert into statutory.waste_bag
                  (id, tenant_id, site_id, barcode, category, weight_grams, pretreatment, closed_at, closed_by, handover_id)
                select gen_random_uuid(), '$tenant', '${lab.tenant.siteId.value}', 'BMW-0001', 'yellow', 900, 'none', now(),
                       gen_random_uuid(), id from handover;
                """,
            )
            val pdf =
                TestDatabase.ownerConnection().use { connection ->
                    connection.createStatement().use { statement ->
                        statement.executeQuery("select file_key from reporting.report_version where tenant_id = '$tenant'").use {
                            check(it.next())
                            StoredFile(it.getString(1))
                        }
                    }
                }
            return Scene(patient, listOf(prescription, pdf))
        }

        /** Moves [tenant]'s records eleven years back; its bills are paid unless not [settled]. */
        private fun age(
            tenant: TestTenant,
            settled: Boolean = true,
        ) {
            val mine = "where tenant_id = '${tenant.tenantId.value}'"
            val by = "interval '11 years'"
            TestDatabase.executeAsOwner(
                """
                update reporting.report_version
                   set signed_at = signed_at - $by, created_at = created_at - $by, retain_until = retain_until - $by $mine;
                update reporting.report
                   set created_at = created_at - $by, ready_at = ready_at - $by, updated_at = updated_at - $by $mine;
                update results.result_revision set recorded_at = recorded_at - $by $mine;
                update results.test_result
                   set created_at = created_at - $by, collected_at = collected_at - $by, accepted_at = accepted_at - $by,
                       received_at = received_at - $by,
                       validated_at = validated_at - $by $mine;
                update orders.prescription set attached_at = attached_at - $by $mine;
                update statutory.waste_bag set closed_at = closed_at - $by $mine;
                update statutory.waste_handover set handed_over_at = handed_over_at - $by $mine;
                update billing.bill set issued_at = issued_at - $by $mine;
                """ + if (settled) "update billing.bill_due set due_paise = 0 $mine;" else "",
            )
        }

        private fun rows(
            tenant: TestTenant,
            table: String,
        ): Int =
            TestDatabase.ownerConnection().use { connection ->
                connection.createStatement().use { statement ->
                    statement.executeQuery("select count(*) from $table where tenant_id = '${tenant.tenantId.value}'").use {
                        it.next()
                        it.getInt(1)
                    }
                }
            }

        private val confirmed =
            object : RetentionSchedule {
                override val entries: List<RetentionEntry> = schedule.entries.map { it.copy(confirmed = true) }
            }

        private fun deleting(
            schedule: RetentionSchedule,
            batchSize: Int = 50,
        ) = RetentionEngine(
            sources,
            schedule,
            holdRepository,
            runs,
            patients,
            keptReports,
            files,
            auditLog,
            RetentionProperties(delete = true, batchSize = batchSize),
            clock,
            transactionManager,
        )

        private fun RetentionRun.of(kind: String): RetentionRun.Kind = kinds.single { it.kind == kind }

        private companion object {
            val DELETED_TABLES =
                listOf(
                    "reporting.report",
                    "reporting.report_version",
                    "reporting.report_version_model",
                    "reporting.delivery",
                    "reporting.sign_batch_item",
                    "results.test_result",
                    "results.result",
                    "results.result_revision",
                    "orders.prescription",
                    "billing.bill",
                    "billing.bill_line",
                    "statutory.waste_handover",
                    "statutory.waste_bag",
                )
        }
    }

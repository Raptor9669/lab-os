package com.labos.platform.internal.audit

import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.Ids
import com.labos.platform.Purpose
import com.labos.platform.internal.db.jooq.Tables.AUDIT_EVENT
import com.labos.test.IntegrationTest
import com.labos.test.TestDatabase
import com.labos.test.TestTenant
import com.labos.test.TestTenants
import com.labos.test.asAdmin
import com.labos.test.asSystem
import com.labos.testkit.Verifies
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.longs.shouldBeGreaterThan
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.jooq.DSLContext
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.dao.DataAccessException
import org.springframework.transaction.support.TransactionTemplate
import tools.jackson.databind.json.JsonMapper

@IntegrationTest
internal class AuditChainTest
    @Autowired
    constructor(
        private val tenants: TestTenants,
        private val auditLog: AuditLog,
        private val sealer: AuditSealer,
        private val anchoring: AuditAnchoring,
        private val verifier: AuditChainVerifier,
        private val runner: AuditJobRunner,
        private val dsl: DSLContext,
        private val transactions: TransactionTemplate,
    ) {
        @Test
        @Verifies("REQ-PLAT-005")
        fun `sealed events form a chain that verifies`() {
            val tenant = tenant()
            tenant.recordEvents(count = 120)

            runner.sealAllTenants()
            val verification = tenant.asSystem { verifier.verifyCurrentTenant() }

            verification.problems.shouldBeEmpty()
            verification.valid shouldBe true
            // Four events from provisioning, then the 120 recorded here, sealed over several batches.
            verification.eventsChecked shouldBe 124
            tenant.unsealedCount() shouldBe 0
        }

        @Test
        @Verifies("REQ-PLAT-005")
        fun `sealing continues the chain across runs`() {
            val tenant = tenant()
            tenant.asSystem { sealer.sealNextBatch() }
            tenant.recordEvents(count = 3)
            tenant.asSystem { sealer.sealNextBatch() } shouldBe 3

            val verification = tenant.asSystem { verifier.verifyCurrentTenant() }
            verification.valid shouldBe true
            verification.eventsChecked shouldBe 7
        }

        @Test
        @Verifies("REQ-PLAT-004")
        fun `the application can neither change nor delete audit events`() {
            val tenant = tenant()
            tenant.asSystem { sealer.sealNextBatch() }

            val update =
                shouldThrow<DataAccessException> {
                    tenant.asSystem {
                        transactions.executeWithoutResult {
                            dsl.update(AUDIT_EVENT).set(AUDIT_EVENT.ACTION, "platform.tenant.forged").execute()
                        }
                    }
                }
            update.mostSpecificCause.message shouldContain "sealed audit events cannot change"

            val delete =
                shouldThrow<DataAccessException> {
                    tenant.asSystem { transactions.executeWithoutResult { dsl.deleteFrom(AUDIT_EVENT).execute() } }
                }
            delete.mostSpecificCause.message shouldContain "permission denied"
        }

        @Test
        @Verifies("REQ-PLAT-004")
        fun `an unsealed event can be sealed but its content cannot change`() {
            val tenant = tenant()

            val failure =
                shouldThrow<DataAccessException> {
                    tenant.asSystem {
                        transactions.executeWithoutResult {
                            dsl
                                .update(AUDIT_EVENT)
                                .set(AUDIT_EVENT.SEQ, 1L)
                                .set(AUDIT_EVENT.HASH, ByteArray(32))
                                .set(AUDIT_EVENT.ENTITY_ID, Ids.new())
                                .execute()
                        }
                    }
                }
            failure.mostSpecificCause.message shouldContain "sealing may not change"
        }

        @Test
        @Verifies("REQ-PLAT-005")
        fun `changing a sealed event's content is detected`() {
            val tenant = tenant()
            tenant.recordEvents(count = 5)
            tenant.asSystem { sealer.sealNextBatch() }

            tamper(tenant, "update platform.audit_event set detail = '{\"forged\": true}' where seq = 3")

            val verification = tenant.asSystem { verifier.verifyCurrentTenant() }
            verification.valid shouldBe false
            // Reported at the changed event only: the events after it still link to its stored hash.
            verification.problems shouldBe listOf("Event 3 does not match its hash: its content changed")
        }

        @Test
        @Verifies("REQ-PLAT-005")
        fun `removing a sealed event is detected`() {
            val tenant = tenant()
            tenant.recordEvents(count = 5)
            tenant.asSystem { sealer.sealNextBatch() }

            tamper(tenant, "delete from platform.audit_event where seq = 4")

            val verification = tenant.asSystem { verifier.verifyCurrentTenant() }
            verification.valid shouldBe false
            verification.eventsChecked shouldBe 8
            verification.problems shouldBe
                listOf("Expected seq 4 but found 5: events are missing", "Event 5 does not link to the event before it")
        }

        @Test
        @Verifies("REQ-PLAT-006")
        fun `rewriting the whole chain after an anchor is detected by the anchor`() {
            val tenant = tenant()
            tenant.recordEvents(count = 3)
            tenant.asSystem { sealer.sealNextBatch() }
            val anchoredSeq = tenant.asSystem { anchoring.anchorChainHead() }
            requireNotNull(anchoredSeq) shouldBeGreaterThan 0

            // An attacker with database access changes an event and recomputes every hash after it,
            // including the chain head. Only the anchor in write-once storage still disagrees.
            tamper(tenant, "update platform.audit_event set detail = '{\"forged\": true}' where seq = 2")
            rehashChain(tenant)

            val verification = tenant.asSystem { verifier.verifyCurrentTenant() }
            verification.valid shouldBe false
            verification.problems shouldBe listOf("Anchor at seq $anchoredSeq does not match the recomputed chain")
        }

        @Test
        @Verifies("REQ-PLAT-006")
        fun `anchoring writes only when the chain has moved`() {
            val tenant = tenant()
            tenant.asSystem { sealer.sealNextBatch() }

            val first = tenant.asSystem { anchoring.anchorChainHead() }
            val second = tenant.asSystem { anchoring.anchorChainHead() }
            tenant.recordEvents(count = 2)
            tenant.asSystem { sealer.sealNextBatch() }
            val third = tenant.asSystem { anchoring.anchorChainHead() }

            first shouldBe 4L
            second shouldBe null
            third shouldBe 6L
            tenant.asSystem { verifier.verifyCurrentTenant() }.anchorsChecked shouldBe 2
        }

        /** A tenant on no plan, so that only provisioning's four events come before a test's own. */
        private fun tenant(): TestTenant = tenants.create(plan = null)

        private fun TestTenant.recordEvents(count: Int) =
            asAdmin {
                transactions.executeWithoutResult {
                    repeat(count) { index ->
                        auditLog.record(
                            AuditEntry(
                                action = "platform.test-record.touched",
                                entityType = "platform.test-record",
                                entityId = Ids.new(),
                                purpose = Purpose.CARE,
                                detail = mapOf("index" to index, "contentHash" to "sha256:$index"),
                            ),
                        )
                    }
                }
            }

        private fun TestTenant.unsealedCount(): Int =
            asSystem { requireNotNull(transactions.execute { dsl.fetchCount(AUDIT_EVENT, AUDIT_EVENT.SEQ.isNull) }) }

        /** Runs SQL as the database owner with the append-only trigger off: what an intruder could do. */
        private fun tamper(
            tenant: TestTenant,
            sql: String,
        ) {
            TestDatabase.ownerConnection().use { connection ->
                connection.autoCommit = false
                connection.createStatement().use { statement ->
                    statement.execute("alter table platform.audit_event disable trigger audit_event_append_only")
                    statement.execute("$sql and tenant_id = '${tenant.tenantId}'")
                    statement.execute("alter table platform.audit_event enable trigger audit_event_append_only")
                }
                connection.commit()
            }
        }

        /**
         * Recomputes every hash and the chain head from the current content, as an intruder would.
         * The hashes need no secret, which is why the anchors live outside the database.
         */
        private fun rehashChain(tenant: TestTenant) {
            val hashing = AuditHashing(JsonMapper())
            val events =
                tenant.asSystem {
                    requireNotNull(transactions.execute { dsl.selectFrom(AUDIT_EVENT).orderBy(AUDIT_EVENT.SEQ).fetch() })
                }
            var previous: ByteArray? = null
            TestDatabase.ownerConnection().use { connection ->
                connection.autoCommit = false
                connection.createStatement().use { it.execute("alter table platform.audit_event disable trigger audit_event_append_only") }
                events.forEach { event ->
                    val seq = requireNotNull(event.seq)
                    val hash = hashing.chainHash(previous, event.content(seq))
                    connection.prepareStatement("update platform.audit_event set prev_hash = ?, hash = ? where id = ?").use {
                        it.setBytes(1, previous)
                        it.setBytes(2, hash)
                        it.setObject(3, event.id)
                        it.executeUpdate()
                    }
                    previous = hash
                }
                connection.prepareStatement("update platform.audit_chain set last_hash = ? where tenant_id = ?").use {
                    it.setBytes(1, previous)
                    it.setObject(2, tenant.tenantId.value)
                    it.executeUpdate()
                }
                connection.createStatement().use { it.execute("alter table platform.audit_event enable trigger audit_event_append_only") }
                connection.commit()
            }
        }
    }

package com.labos.platform.internal.restore

import com.labos.platform.internal.audit.AuditSealer
import com.labos.test.IntegrationTest
import com.labos.test.TestDatabase
import com.labos.test.TestTenant
import com.labos.test.TestTenants
import com.labos.test.asSystem
import com.labos.testkit.Verifies
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.longs.shouldBeGreaterThan
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import java.time.Duration
import java.time.Instant

@IntegrationTest
internal class RestoreCheckTest
    @Autowired
    constructor(
        private val tenants: TestTenants,
        private val checks: RestoreChecks,
        private val sealer: AuditSealer,
    ) {
        @Test
        @Verifies("REQ-OPS-004")
        fun `a sound database passes, with each tenant's chain and its newest event`() {
            val tenant = sealedTenant()

            val report = checks.check(listOf(tenant.tenantId))

            val checked = report.tenants.single()
            checked.valid shouldBe true
            checked.eventsChecked shouldBeGreaterThan 0
            checked.unsealedEvents shouldBe 0
            checked.newestEventAt.shouldNotBeNull()
            report.tablesWithoutIsolation.shouldBeEmpty()
            report.tablesOwnedByApplication.shouldBeEmpty()
            report.recoveryPoint shouldBe checked.newestEventAt
            report.passed shouldBe true
        }

        @Test
        @Verifies("REQ-OPS-004")
        fun `a tenant whose chain was changed fails the check`() {
            val tenant = sealedTenant()
            TestDatabase.ownerConnection().use { connection ->
                connection.autoCommit = false
                connection.createStatement().use { statement ->
                    statement.execute("alter table platform.audit_event disable trigger audit_event_append_only")
                    statement.execute(
                        "update platform.audit_event set detail = '{\"changed\": true}' where seq = 1 and tenant_id = '${tenant.tenantId}'",
                    )
                    statement.execute("alter table platform.audit_event enable trigger audit_event_append_only")
                }
                connection.commit()
            }

            val report = checks.check(listOf(tenant.tenantId))

            report.tenants.single().problems shouldContain "Event 1 does not match its hash: its content changed"
            report.passed shouldBe false
        }

        @Test
        @Verifies("REQ-OPS-004")
        fun `the data lost runs from the newest restored event to the declared failure`() {
            val recoveryPoint = Instant.parse("2027-03-01T05:27:00Z")

            RestoreCheckReport.dataLoss(recoveryPoint, Instant.parse("2027-03-01T05:30:00Z")) shouldBe Duration.ofMinutes(3)
            RestoreCheckReport.dataLoss(recoveryPoint, Instant.parse("2027-03-01T05:20:00Z")) shouldBe Duration.ZERO
            RestoreCheckReport.dataLoss(recoveryPoint, null) shouldBe null
            RestoreCheckReport.dataLoss(null, Instant.parse("2027-03-01T05:30:00Z")) shouldBe null
        }

        private fun sealedTenant(): TestTenant =
            tenants.create(plan = null).also { tenant -> tenant.asSystem { sealer.sealNextBatch() } }
    }

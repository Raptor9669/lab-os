package com.labos.platform

import com.labos.platform.internal.db.jooq.Tables.APP_USER
import com.labos.platform.internal.db.jooq.Tables.SITE
import com.labos.test.IntegrationTest
import com.labos.test.TestTenants
import com.labos.test.asAdmin
import com.labos.testkit.Verifies
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.jooq.DSLContext
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.dao.DataAccessException
import org.springframework.transaction.support.TransactionTemplate
import java.time.OffsetDateTime

@IntegrationTest
class TenantIsolationTest
    @Autowired
    constructor(
        private val tenants: TestTenants,
        private val dsl: DSLContext,
        private val transactions: TransactionTemplate,
    ) {
        @Test
        @Verifies("REQ-PLAT-001")
        fun `a tenant sees only its own rows`() {
            val a = tenants.create("Lab A")
            val b = tenants.create("Lab B")

            val sitesSeenByA = a.asAdmin { readOnly { dsl.select(SITE.ID).from(SITE).fetch(SITE.ID) } }
            val sitesSeenByB = b.asAdmin { readOnly { dsl.select(SITE.ID).from(SITE).fetch(SITE.ID) } }

            sitesSeenByA shouldContainExactly listOf(a.siteId.value)
            sitesSeenByB shouldContainExactly listOf(b.siteId.value)
        }

        @Test
        @Verifies("REQ-PLAT-001")
        fun `a tenant cannot write rows for another tenant`() {
            val a = tenants.create()
            val b = tenants.create()

            val failure =
                shouldThrow<DataAccessException> {
                    a.asAdmin {
                        transactions.executeWithoutResult {
                            val now = OffsetDateTime.now()
                            dsl
                                .insertInto(SITE)
                                .set(SITE.ID, Ids.new())
                                .set(SITE.TENANT_ID, b.tenantId.value)
                                .set(SITE.CODE, "EVIL")
                                .set(SITE.NAME, "Planted site")
                                .set(SITE.STATE_CODE, "IN-DL")
                                .set(SITE.PINCODE, "110001")
                                .set(SITE.STATUS, "active")
                                .set(SITE.CREATED_AT, now)
                                .set(SITE.UPDATED_AT, now)
                                .set(SITE.VERSION, 1)
                                .execute()
                        }
                    }
                }
            failure.mostSpecificCause.message shouldContain "row-level security"
        }

        @Test
        @Verifies("REQ-PLAT-001")
        fun `a tenant cannot update another tenant's rows`() {
            val a = tenants.create()
            val b = tenants.create()

            val updated =
                a.asAdmin {
                    transactions.execute {
                        dsl.update(APP_USER).set(APP_USER.DISPLAY_NAME, "Hijacked").where(APP_USER.ID.eq(b.adminUserId.value)).execute()
                    }
                }

            updated shouldBe 0
        }

        @Test
        @Verifies("REQ-PLAT-002")
        fun `with no tenant set, tenant tables return nothing`() {
            tenants.create()

            val inTransaction = readOnly { dsl.fetchCount(SITE) }
            val outsideTransaction = dsl.fetchCount(SITE)

            inTransaction shouldBe 0
            outsideTransaction shouldBe 0
        }

        @Test
        @Verifies("REQ-PLAT-002")
        fun `a pooled connection never carries one tenant into the next transaction`() {
            val a = tenants.create()
            val b = tenants.create()

            // Alternate tenants many times over the pool; any leaked setting would show up as a
            // site of the wrong tenant.
            repeat(times = 25) {
                a.asAdmin { readOnly { dsl.select(SITE.TENANT_ID).from(SITE).fetch(SITE.TENANT_ID) } }.toSet() shouldBe
                    setOf(a.tenantId.value)
                b.asAdmin { readOnly { dsl.select(SITE.TENANT_ID).from(SITE).fetch(SITE.TENANT_ID) } }.toSet() shouldBe
                    setOf(b.tenantId.value)
                readOnly { dsl.select(SITE.TENANT_ID).from(SITE).fetch(SITE.TENANT_ID) }.shouldBeEmpty()
            }
        }

        @Test
        @Verifies("REQ-PLAT-002")
        fun `the tenant cannot change inside a transaction or switch to another tenant`() {
            val a = tenants.create()
            val b = tenants.create()

            shouldThrow<IllegalStateException> {
                transactions.executeWithoutResult { TenantContext.runAs(a.tenantId) { } }
            }.message shouldContain "before starting a transaction"
            shouldThrow<IllegalStateException> {
                TenantContext.runAs(a.tenantId) { TenantContext.runAs(b.tenantId) { } }
            }.message shouldContain "cannot switch"
        }

        private fun <T> readOnly(block: () -> T): T =
            requireNotNull(
                TransactionTemplate(requireNotNull(transactions.transactionManager)).apply { isReadOnly = true }.execute { block() },
            )
    }

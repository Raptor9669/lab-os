package com.labos.saas.internal.app

import com.labos.platform.Entitlements
import com.labos.platform.IST
import com.labos.platform.internal.db.jooq.Tables.AUDIT_EVENT
import com.labos.platform.todayInIst
import com.labos.saas.events.PlanChanged
import com.labos.saas.internal.domain.AlreadySubscribed
import com.labos.saas.internal.domain.NotSubscribed
import com.labos.saas.internal.domain.RenewalNotInFuture
import com.labos.saas.internal.domain.RenewalNotLater
import com.labos.saas.internal.domain.UnknownPlan
import com.labos.test.IntegrationTest
import com.labos.test.TestTenant
import com.labos.test.TestTenants
import com.labos.test.asAdmin
import com.labos.test.asSystem
import com.labos.test.probe.ProbeEventListener
import com.labos.testkit.Verifies
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainAll
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.comparables.shouldBeLessThanOrEqualTo
import io.kotest.matchers.shouldBe
import org.awaitility.Awaitility.await
import org.jooq.DSLContext
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock
import java.time.Duration
import java.time.Instant

@IntegrationTest
@Verifies("REQ-SAAS-003")
internal class SubscriptionsTest
    @Autowired
    constructor(
        private val tenants: TestTenants,
        private val subscriptions: Subscriptions,
        private val entitlements: Entitlements,
        private val entitlementsAt: EntitlementsAt,
        private val events: ProbeEventListener,
        private val dsl: DSLContext,
        private val transactions: TransactionTemplate,
        private val clock: Clock,
    ) {
        /** Test tenants start with their term ending a year from today. */
        private val renewal: Instant get() = clock.todayInIst().plusYears(1).atStartOfDay(IST).toInstant()

        @Test
        fun `an upgrade starts at once`() {
            val tenant = tenants.create(plan = "solo")

            val change = subscriptions.change(tenant.tenantId, "lab")

            change.plan shouldBe "lab"
            change.effectiveFrom shouldBeLessThanOrEqualTo Instant.now()
            tenant.asAdmin { entitlements.limitOf(USERS) shouldBe 10L }
        }

        @Test
        fun `a downgrade starts at renewal`() {
            val tenant = tenants.create(plan = "lab")

            val change = subscriptions.change(tenant.tenantId, "solo")

            change.effectiveFrom shouldBe renewal
            tenant.asAdmin { entitlements.limitOf(USERS) shouldBe 10L }
            entitlementsAt(tenant, renewal.minusSeconds(1)).limits[USERS] shouldBe 10L
            entitlementsAt(tenant, renewal).limits[USERS] shouldBe 3L
        }

        @Test
        fun `the next move cancels one still waiting, and moving to the current plan stays on it`() {
            val tenant = tenants.create(plan = "lab")

            subscriptions.change(tenant.tenantId, "solo")
            subscriptions.change(tenant.tenantId, "lab").plan shouldBe "lab"
            entitlementsAt(tenant, renewal).limits[USERS] shouldBe 10L

            subscriptions.change(tenant.tenantId, "solo")
            subscriptions.change(tenant.tenantId, "chain")
            tenant.asAdmin { entitlements.limitOf(USERS) shouldBe 30L }
            entitlementsAt(tenant, renewal).limits[USERS] shouldBe 30L
        }

        @Test
        fun `a lab starts on one plan, with a renewal date after today, and changes only once on one`() {
            val subscribed = tenants.create(plan = "lab")
            val nextYear = clock.todayInIst().plusYears(1)
            shouldThrow<AlreadySubscribed> { subscriptions.start(subscribed.tenantId, "solo", nextYear) }

            val unsubscribed = tenants.create(plan = null)
            shouldThrow<RenewalNotInFuture> { subscriptions.start(unsubscribed.tenantId, "solo", clock.todayInIst()) }
            shouldThrow<UnknownPlan> { subscriptions.start(unsubscribed.tenantId, "gold", nextYear) }.code shouldBe "SAAS_PLAN_UNKNOWN"
            shouldThrow<NotSubscribed> { subscriptions.change(unsubscribed.tenantId, "solo") }
        }

        @Test
        @Verifies("REQ-SAAS-012")
        fun `a renewal moves the end of the term on, and a move waiting for it still starts when it was going to`() {
            val tenant = tenants.create(plan = "lab")
            val today = clock.todayInIst()
            shouldThrow<RenewalNotLater> { subscriptions.renew(tenant.tenantId, today.plusYears(1)) }
            shouldThrow<RenewalNotLater> { subscriptions.renew(tenant.tenantId, today) }
            shouldThrow<NotSubscribed> { subscriptions.renew(tenants.create(plan = null).tenantId, today.plusYears(2)) }

            subscriptions.change(tenant.tenantId, "solo").effectiveFrom shouldBe renewal
            val renewed = subscriptions.renew(tenant.tenantId, today.plusYears(2))

            // The downgrade asked for still starts at the end of the term it waited for.
            renewed.plan shouldBe "solo"
            renewed.effectiveFrom shouldBe renewal
            tenant.asAdmin { entitlements.limitOf(USERS) shouldBe 10L }
            entitlementsAt(tenant, renewal).limits[USERS] shouldBe 3L
            // A move asked for in the new term waits for its end, not the old one's.
            val secondTerm = today.plusYears(2).atStartOfDay(IST).toInstant()
            val plain = tenants.create(plan = "lab")
            subscriptions.renew(plain.tenantId, today.plusYears(2)).plan shouldBe "lab"
            subscriptions.change(plain.tenantId, "solo").effectiveFrom shouldBe secondTerm
            auditedActions(plain) shouldContain "saas.subscription.renewed"
            auditedActions(tenant) shouldContainAll listOf("saas.subscription.cancelled", "saas.subscription.renewed")
        }

        @Test
        fun `every change is audited, and listeners hear when the new plan starts`() {
            val tenant = tenants.create(plan = "lab")
            val downgrade = subscriptions.change(tenant.tenantId, "solo")
            subscriptions.change(tenant.tenantId, "chain")

            auditedActions(tenant) shouldContainExactly
                listOf("saas.subscription.started", "saas.subscription.changed", "saas.subscription.cancelled", "saas.subscription.changed")

            val heard =
                await()
                    .atMost(DELIVERY)
                    .until({ events.deliveredTo(tenant.tenantId, PlanChanged::class.java) }, { it.size == 3 })
                    .sortedBy { it.occurredAt }
            heard.map { it.plan } shouldContainExactly listOf("lab", "solo", "chain")
            heard[1].effectiveFrom shouldBe downgrade.effectiveFrom
        }

        private fun auditedActions(tenant: TestTenant): List<String> =
            tenant.asSystem {
                checkNotNull(
                    transactions.execute {
                        dsl
                            .select(AUDIT_EVENT.ACTION)
                            .from(AUDIT_EVENT)
                            .where(AUDIT_EVENT.ACTION.startsWith("saas.subscription."))
                            .orderBy(AUDIT_EVENT.ID)
                            .fetch(AUDIT_EVENT.ACTION)
                    },
                ).filterNotNull()
            }

        private companion object {
            const val USERS = "platform.users"
            val DELIVERY: Duration = Duration.ofSeconds(10)
        }
    }

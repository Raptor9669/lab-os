package com.labos.saas.internal.app

import com.labos.platform.Entitlements
import com.labos.platform.FeatureNotIncluded
import com.labos.platform.PlanLimitReached
import com.labos.platform.TenantEntitlements
import com.labos.test.IntegrationTest
import com.labos.test.TestTenants
import com.labos.test.asAdmin
import com.labos.testkit.Verifies
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import java.time.Duration
import java.time.Instant

@IntegrationTest
@Verifies("REQ-SAAS-002")
internal class EntitlementsTest
    @Autowired
    constructor(
        private val tenants: TestTenants,
        private val entitlements: Entitlements,
        private val subscriptions: Subscriptions,
        private val entitlementsAt: EntitlementsAt,
    ) {
        @Test
        fun `a lab has the features its plan includes and the limits it sets`() {
            tenants.create(plan = "solo").asAdmin {
                entitlements.includes(PATIENTS) shouldBe true
                entitlements.limitOf(USERS) shouldBe 3L
                entitlements.current() shouldBe
                    TenantEntitlements(
                        setOf(
                            PATIENTS,
                            TESTS,
                            RATES,
                            VISITS,
                            BILLS,
                            SAMPLES,
                            DEVICES,
                            ANALYZERS,
                            RESULTS,
                            REPORTS,
                            QC,
                            ACCREDITATION,
                            LIS_VERIFICATION,
                            TAT_BOARD,
                            MIS,
                        ),
                        mapOf(
                            USERS to 3L,
                            MONTHLY_VISITS to 3_000L,
                            ANALYZER_INTERFACES to 1L,
                        ),
                    )
            }
            tenants.create(plan = "comply").asAdmin {
                entitlements.includes(PATIENTS) shouldBe false
                shouldThrow<FeatureNotIncluded> { entitlements.require(PATIENTS) }.code shouldBe "PLATFORM_FEATURE_NOT_INCLUDED"
            }
        }

        @Test
        fun `a lab on no plan has no feature, and every limit is zero`() {
            tenants.create(plan = null).asAdmin {
                entitlements.current() shouldBe
                    TenantEntitlements(emptySet(), mapOf(USERS to 0L, MONTHLY_VISITS to 0L, ANALYZER_INTERFACES to 0L))
                shouldThrow<PlanLimitReached> { entitlements.requireRoom(USERS, inUse = 0) }
            }
        }

        @Test
        fun `adding beyond a limit is refused, and a limit the plan doesn't set allows any number`() {
            tenants.create(plan = "solo").asAdmin {
                entitlements.requireRoom(USERS, inUse = 2)
                shouldThrow<PlanLimitReached> { entitlements.requireRoom(USERS, inUse = 3) }.code shouldBe "PLATFORM_PLAN_LIMIT_REACHED"
                shouldThrow<PlanLimitReached> { entitlements.requireRoom(USERS, inUse = 1, adding = 3) }
            }
            tenants.create(plan = "enterprise").asAdmin {
                entitlements.limitOf(USERS) shouldBe null
                entitlements.requireRoom(USERS, inUse = 10_000)
            }
        }

        @Test
        fun `overrides change one lab's entitlements, and the one that started later wins`() {
            val tenant = tenants.create(plan = "comply")
            subscriptions.overrideFeature(tenant.tenantId, PATIENTS, included = true, reason = "Trying the LIS")
            subscriptions.overrideLimit(tenant.tenantId, USERS, 5, reason = "Contract")
            subscriptions.overrideLimit(tenant.tenantId, USERS, 8, reason = "Contract, amended")
            tenant.asAdmin {
                entitlements.current() shouldBe
                    TenantEntitlements(setOf(PATIENTS), mapOf(USERS to 8L, MONTHLY_VISITS to 0L, ANALYZER_INTERFACES to 0L))
            }

            subscriptions.overrideFeature(tenant.tenantId, PATIENTS, included = false, reason = "Trial over")
            subscriptions.overrideLimit(tenant.tenantId, USERS, null, reason = "Contract, no user limit")
            tenant.asAdmin {
                entitlements.current() shouldBe
                    TenantEntitlements(
                        emptySet(),
                        mapOf(USERS to null, MONTHLY_VISITS to 0L, ANALYZER_INTERFACES to 0L),
                        readOnly = setOf(PATIENTS),
                    )
            }

            val other = tenants.create(plan = "comply")
            other.asAdmin { entitlements.includes(PATIENTS) shouldBe false }
        }

        @Test
        @Verifies("REQ-SAAS-015")
        fun `what a lab recorded while its plan had a feature stays readable after it moves down, and nothing more is added`() {
            val tenant = tenants.create(plan = "solo")
            tenant.asAdmin { entitlements.current().readOnly shouldBe emptySet() }
            val waiting = subscriptions.change(tenant.tenantId, "comply")

            val before = entitlementsAt(tenant, waiting.effectiveFrom.minusSeconds(1))
            val after = entitlementsAt(tenant, waiting.effectiveFrom)

            before.readOnly shouldBe emptySet()
            after.features shouldBe emptySet()
            after.readOnly shouldBe before.features
            tenants.create(plan = "comply").asAdmin {
                shouldThrow<FeatureNotIncluded> { entitlements.requireReadable(BILLS) }
            }
        }

        @Test
        fun `an override ends when it says`() {
            val tenant = tenants.create(plan = "comply")
            val end = Instant.now().plus(Duration.ofDays(7))
            subscriptions.overrideFeature(tenant.tenantId, PATIENTS, included = true, reason = "A week's trial", until = end)

            tenant.asAdmin { entitlements.includes(PATIENTS) shouldBe true }
            entitlementsAt(tenant, end.minusSeconds(1)).features shouldBe setOf(PATIENTS)
            entitlementsAt(tenant, end).features shouldBe emptySet()
        }

        @Test
        fun `an override needs a reason and an end after its start, and a limit is never negative`() {
            val tenant = tenants.create(plan = "comply")
            listOf<() -> Unit>(
                { subscriptions.overrideFeature(tenant.tenantId, PATIENTS, included = true, reason = " ") },
                {
                    subscriptions.overrideFeature(
                        tenant.tenantId,
                        PATIENTS,
                        included = true,
                        reason = "Trial",
                        until = Instant.now().minusSeconds(1),
                    )
                },
                { subscriptions.overrideLimit(tenant.tenantId, USERS, -1, reason = "Contract") },
            ).forEach { attempt ->
                shouldThrow<com.labos.saas.internal.domain.InvalidOverride> { attempt() }.code shouldBe
                    "SAAS_OVERRIDE_INVALID"
            }
        }

        @Test
        fun `asking about a feature or limit no module declares is a programming error`() {
            tenants.create().asAdmin {
                shouldThrow<IllegalArgumentException> { entitlements.includes("identity.typo") }
                shouldThrow<IllegalArgumentException> { entitlements.limitOf("platform.typo") }
            }
            shouldThrow<IllegalArgumentException> {
                subscriptions.overrideFeature(tenants.create().tenantId, "identity.typo", true, "Trial")
            }
        }

        private companion object {
            const val PATIENTS = "identity.patients"
            const val TESTS = "catalog.tests"
            const val RATES = "pricing.rates"
            const val VISITS = "orders.visits"
            const val BILLS = "billing.bills"
            const val SAMPLES = "specimen.samples"
            const val DEVICES = "connect.devices"
            const val ANALYZERS = "instruments.analyzers"
            const val RESULTS = "results.results"
            const val REPORTS = "reporting.reports"
            const val QC = "quality.qc"
            const val ACCREDITATION = "quality.accreditation"
            const val LIS_VERIFICATION = "quality.lis-verification"
            const val TAT_BOARD = "analytics.tat"
            const val MIS = "analytics.mis"
            const val ANALYZER_INTERFACES = "instruments.analyzer-interfaces"
            const val MONTHLY_VISITS = "orders.monthly-visits"
            const val USERS = "platform.users"
        }
    }

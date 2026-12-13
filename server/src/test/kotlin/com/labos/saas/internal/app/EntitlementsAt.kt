package com.labos.saas.internal.app

import com.labos.platform.TenantEntitlements
import com.labos.saas.internal.db.EntitlementOverrideRepository
import com.labos.saas.internal.db.SubscriptionRepository
import com.labos.saas.internal.domain.DeclaredEntitlements
import com.labos.saas.internal.domain.PlanCatalogue
import com.labos.test.TestTenant
import com.labos.test.asSystem
import org.springframework.stereotype.Component
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

/** A lab's entitlements at another time than now, such as after a renewal or an override's end. */
@Component
internal class EntitlementsAt(
    private val catalogue: PlanCatalogue,
    private val declared: DeclaredEntitlements,
    private val subscriptions: SubscriptionRepository,
    private val overrides: EntitlementOverrideRepository,
    private val transactions: TransactionTemplate,
) {
    operator fun invoke(
        tenant: TestTenant,
        instant: Instant,
    ): TenantEntitlements {
        val at = PlanEntitlements(catalogue, declared, subscriptions, overrides, Clock.fixed(instant, ZoneOffset.UTC))
        return tenant.asSystem { checkNotNull(transactions.execute { at.current() }) }
    }
}

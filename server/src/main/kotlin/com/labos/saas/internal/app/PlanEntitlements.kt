package com.labos.saas.internal.app

import com.labos.platform.Entitlements
import com.labos.platform.FeatureNotIncluded
import com.labos.platform.PlanLimitReached
import com.labos.platform.TenantEntitlements
import com.labos.saas.internal.db.EntitlementOverrideRepository
import com.labos.saas.internal.db.SubscriptionRepository
import com.labos.saas.internal.domain.DeclaredEntitlements
import com.labos.saas.internal.domain.PlanCatalogue
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Instant

/**
 * The current lab's entitlements (guide §22.4): the plan version its subscription is on, then its
 * overrides, the later-starting winning, then the compliance features those come with (REQ-SAAS-005).
 * A lab on no plan has no feature, and every limit is zero.
 * Each check reads the subscription in its own read-only transaction, or joins the caller's.
 */
@Service
internal class PlanEntitlements(
    private val catalogue: PlanCatalogue,
    private val declared: DeclaredEntitlements,
    private val subscriptions: SubscriptionRepository,
    private val overrides: EntitlementOverrideRepository,
    private val clock: Clock,
) : Entitlements {
    @Transactional(readOnly = true)
    override fun includes(feature: String): Boolean {
        declared.requireFeature(feature)
        return feature in current().features
    }

    @Transactional(readOnly = true)
    override fun require(feature: String) {
        if (!includes(feature)) throw FeatureNotIncluded(feature)
    }

    @Transactional(readOnly = true)
    override fun requireReadable(feature: String) {
        if (!includes(feature) && feature !in current().readOnly) throw FeatureNotIncluded(feature)
    }

    @Transactional(readOnly = true)
    override fun limitOf(limit: String): Long? {
        declared.requireLimit(limit)
        return current().limits[limit]
    }

    @Transactional(readOnly = true)
    override fun requireRoom(
        limit: String,
        inUse: Long,
        adding: Long,
    ) {
        require(inUse >= 0 && adding > 0) { "Counts are never negative, and something must be added" }
        val allowed = limitOf(limit) ?: return
        if (inUse + adding > allowed) throw PlanLimitReached(limit, allowed)
    }

    @Transactional(readOnly = true)
    override fun current(): TenantEntitlements = at(clock.instant())

    /** Every feature the lab has had by [instant], from a plan or an override. */
    private fun everHeldBy(instant: Instant): Set<String> {
        val planned = subscriptions.startedBy(instant).flatMap { catalogue.version(it.plan, it.version).features }
        val added = overrides.featuresAddedBy(instant).filter { it in declared.features }
        return declared.withCompliance((planned + added).toSet())
    }

    private fun at(instant: Instant): TenantEntitlements {
        val plan = subscriptions.inForceAt(instant)?.let { catalogue.version(it.plan, it.version) }
        val features = plan?.features.orEmpty().toMutableSet()
        val limits = declared.limits.associateWithTo(mutableMapOf()) { limit -> if (plan == null) 0L else plan.limitOf(limit) }
        // An override of something no module declares any more changes nothing.
        overrides
            .inForceAt(instant)
            .filter { it.entitlement in declared.features || it.entitlement in declared.limits }
            .forEach { override ->
                when {
                    !override.isFeature -> limits[override.entitlement] = override.limit
                    override.included == true -> features += override.entitlement
                    else -> features -= override.entitlement
                }
            }
        // Last, so that neither an old version of the plan nor an override leaves a compliance feature out.
        val included = declared.withCompliance(features)
        return TenantEntitlements(included, limits, readOnly = everHeldBy(instant) - included)
    }
}

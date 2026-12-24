package com.labos.saas.internal.app

import com.labos.platform.Actor
import com.labos.platform.ActorContext
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.IST
import com.labos.platform.Ids
import com.labos.platform.ResourceNotFound
import com.labos.platform.TenantContext
import com.labos.platform.TenantId
import com.labos.platform.nowMicros
import com.labos.saas.events.PlanChanged
import com.labos.saas.internal.db.EntitlementOverride
import com.labos.saas.internal.db.EntitlementOverrideRepository
import com.labos.saas.internal.db.Subscription
import com.labos.saas.internal.db.SubscriptionRepository
import com.labos.saas.internal.domain.AlreadySubscribed
import com.labos.saas.internal.domain.ComplianceNotForSale
import com.labos.saas.internal.domain.DeclaredEntitlements
import com.labos.saas.internal.domain.InvalidOverride
import com.labos.saas.internal.domain.NotSubscribed
import com.labos.saas.internal.domain.PlanCatalogue
import com.labos.saas.internal.domain.PlanMoveLosesFeatures
import com.labos.saas.internal.domain.PlanVersion
import com.labos.saas.internal.domain.RenewalNotInFuture
import com.labos.saas.internal.domain.RenewalNotLater
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** Where a lab's plan change leaves it: on [plan] version [version] from [effectiveFrom]. */
data class PlanChange(
    val plan: String,
    val version: Int,
    val effectiveFrom: Instant,
)

/**
 * Puts labs on plans and overrides their entitlements (implementation guide §22.4, plan §5.2).
 * Our own team runs it, at onboarding and later from the ops console; labs never reach it.
 *
 * A lab moves to a plan's latest version. A move to a higher tier is an upgrade and starts at
 * once; any other move starts at renewal. A move still waiting to start is cancelled by the next.
 * Each term the lab pays for is recorded as a renewal, which moves the end of its term on.
 * Every change is audited, and a plan change publishes [PlanChanged].
 */
@Service
class Subscriptions internal constructor(
    private val transactions: TransactionTemplate,
    private val catalogue: PlanCatalogue,
    private val declared: DeclaredEntitlements,
    private val subscriptions: SubscriptionRepository,
    private val overrides: EntitlementOverrideRepository,
    private val auditLog: AuditLog,
    private val events: ApplicationEventPublisher,
    private val clock: Clock,
) {
    /** Puts a lab on its first plan, from now, with its paid term ending on [renewsOn]. */
    fun start(
        tenant: TenantId,
        plan: String,
        renewsOn: LocalDate,
        actor: Actor = Actor.SYSTEM,
    ): PlanChange =
        within(tenant, actor) {
            val now = clock.nowMicros()
            if (!renewsOn.isAfter(now.atZone(IST).toLocalDate())) throw RenewalNotInFuture()
            if (subscriptions.any()) throw AlreadySubscribed()
            subscribe(catalogue.latest(plan), effectiveFrom = now, renewsOn, now, "saas.subscription.started")
        }

    /**
     * Moves a lab to [plan]: at once for a higher tier, at renewal otherwise. Moving to the version
     * it is already on keeps it there, and cancels any move still waiting to start. With [atOnce] a move
     * that would wait starts now, such as to a newer version of the lab's own plan, if it takes nothing
     * away (ADR-146). A term paid for while a move waited stays paid, though the move is cancelled.
     */
    fun change(
        tenant: TenantId,
        plan: String,
        atOnce: Boolean = false,
        actor: Actor = Actor.SYSTEM,
    ): PlanChange =
        within(tenant, actor) {
            val now = clock.nowMicros()
            val current = subscriptions.inForceAt(now) ?: throw NotSubscribed()
            val present = catalogue.version(current.plan, current.version)
            val target = catalogue.latest(plan)
            val same = target.plan == current.plan && target.version == current.version
            val upgrade = target.tier > present.tier
            val losesAtOnce = atOnce && !same && !upgrade
            if (losesAtOnce && !target.keepsAllOf(present)) throw PlanMoveLosesFeatures()
            val paidUntil = listOfNotNull(current.renewsOn, subscriptions.startingAfter(now)?.renewsOn).max()
            cancelWaiting(now)
            when {
                same && paidUntil == current.renewsOn -> {
                    PlanChange(current.plan, current.version, current.effectiveFrom)
                }

                same -> {
                    subscribe(target, effectiveFrom = now, paidUntil, now, "saas.subscription.renewed")
                }

                else -> {
                    val renewal = current.renewsOn.atStartOfDay(IST).toInstant()
                    val from = if (upgrade || atOnce || renewal.isBefore(now)) now else renewal
                    subscribe(target, from, paidUntil, now, "saas.subscription.changed")
                }
            }
        }

    /**
     * Records that a lab has paid for another term, which ends on [renewsOn]: later than today and
     * than the term it has. A move waiting for the renewal still starts when it was going to, on
     * the new term. Without it a term that has ended stays ended, and any move starts at once.
     */
    fun renew(
        tenant: TenantId,
        renewsOn: LocalDate,
        actor: Actor = Actor.SYSTEM,
    ): PlanChange =
        within(tenant, actor) {
            val now = clock.nowMicros()
            val current = subscriptions.inForceAt(now) ?: throw NotSubscribed()
            if (!renewsOn.isAfter(now.atZone(IST).toLocalDate()) || !renewsOn.isAfter(current.renewsOn)) throw RenewalNotLater()
            val waiting = subscriptions.startingAfter(now)
            cancelWaiting(now)
            val next = waiting ?: current
            subscribe(catalogue.version(next.plan, next.version), waiting?.effectiveFrom ?: now, renewsOn, now, "saas.subscription.renewed")
        }

    /** Includes [feature] for a lab, or leaves it out, from now until [until] or for good: the override's ID. */
    fun overrideFeature(
        tenant: TenantId,
        feature: String,
        included: Boolean,
        reason: String,
        until: Instant? = null,
        actor: Actor = Actor.SYSTEM,
    ): UUID {
        declared.requireFeature(feature)
        if (declared.isCompliance(feature)) throw ComplianceNotForSale()
        return override(tenant, feature, included, limit = null, reason, until, actor)
    }

    /** Sets a lab's [limit] to [value], or to none when it is null, from now until [until] or for good. */
    fun overrideLimit(
        tenant: TenantId,
        limit: String,
        value: Long?,
        reason: String,
        until: Instant? = null,
        actor: Actor = Actor.SYSTEM,
    ): UUID {
        declared.requireLimit(limit)
        if (value != null && value < 0) throw InvalidOverride("A limit is never negative")
        return override(tenant, limit, included = null, value, reason, until, actor)
    }

    private fun override(
        tenant: TenantId,
        entitlement: String,
        included: Boolean?,
        limit: Long?,
        reason: String,
        until: Instant?,
        actor: Actor,
    ): UUID =
        within(tenant, actor) {
            val now = clock.nowMicros()
            if (reason.isBlank()) throw InvalidOverride("Say why the lab's entitlement changes")
            if (until != null && !until.isAfter(now)) throw InvalidOverride("An override must end after it starts")
            val override = EntitlementOverride(Ids.new(), entitlement, included, limit, reason.trim(), now, until)
            overrides.insert(override, now, ActorContext.current().userId?.value)
            auditLog.record(
                AuditEntry(
                    "saas.entitlement-override.created",
                    "saas.entitlement-override",
                    override.id,
                    purpose = null,
                    detail = mapOf("entitlement" to entitlement, "included" to included, "limit" to limit, "until" to until?.toString()),
                ),
            )
            override.id
        }

    /** Ends the lab's override [id] now, so its plan decides again. */
    fun endOverride(
        tenant: TenantId,
        id: UUID,
        actor: Actor = Actor.SYSTEM,
    ): Unit =
        within(tenant, actor) {
            if (!overrides.end(id, clock.nowMicros())) throw ResourceNotFound("saas.entitlement-override")
            auditLog.record(AuditEntry("saas.entitlement-override.ended", "saas.entitlement-override", id, purpose = null))
        }

    /** Cancels the move still waiting to start after [now], if there is one: another takes its place. */
    private fun cancelWaiting(now: Instant) {
        subscriptions.cancelStartingAfter(now).forEach { cancelled ->
            auditLog.record(AuditEntry("saas.subscription.cancelled", SUBSCRIPTION, cancelled, purpose = null))
        }
    }

    private fun subscribe(
        target: PlanVersion,
        effectiveFrom: Instant,
        renewsOn: LocalDate,
        now: Instant,
        action: String,
    ): PlanChange {
        val subscription = Subscription(Ids.new(), target.plan, target.version, effectiveFrom, renewsOn)
        subscriptions.insert(subscription, now, ActorContext.current().userId?.value)
        auditLog.record(
            AuditEntry(
                action,
                SUBSCRIPTION,
                subscription.id,
                purpose = null,
                detail =
                    mapOf(
                        "plan" to target.plan,
                        "version" to target.version,
                        "effectiveFrom" to effectiveFrom.toString(),
                        "renewsOn" to renewsOn.toString(),
                    ),
            ),
        )
        events.publishEvent(PlanChanged(Ids.new(), TenantContext.current(), now, target.plan, target.version, effectiveFrom))
        return PlanChange(target.plan, target.version, effectiveFrom)
    }

    /** Runs [work] in one transaction, for [tenant] and as [actor], like tenant provisioning. */
    private fun <T : Any> within(
        tenant: TenantId,
        actor: Actor,
        work: () -> T,
    ): T = TenantContext.runAs(tenant) { ActorContext.runAs(actor) { requireNotNull(transactions.execute { work() }) } }

    private companion object {
        const val SUBSCRIPTION = "saas.tenant-subscription"
    }
}

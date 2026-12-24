package com.labos.saas.internal.db

import com.labos.platform.TenantContext
import com.labos.platform.atUtc
import com.labos.saas.internal.db.jooq.Tables.TENANT_SUBSCRIPTION
import com.labos.saas.internal.db.jooq.tables.records.TenantSubscriptionRecord
import org.jooq.DSLContext
import org.jooq.impl.DSL.selectOne
import org.springframework.stereotype.Repository
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** A lab's move onto a plan version, from [effectiveFrom] (guide §22.4). */
internal data class Subscription(
    val id: UUID,
    val plan: String,
    val version: Int,
    val effectiveFrom: Instant,
    val renewsOn: LocalDate,
)

/** The current tenant's subscriptions. Row-level security limits every query to that tenant. */
@Repository
internal class SubscriptionRepository(
    private val dsl: DSLContext,
) {
    /** The subscription in force at [at]: the latest one started by then and not cancelled. */
    fun inForceAt(at: Instant): Subscription? =
        dsl
            .selectFrom(TENANT_SUBSCRIPTION)
            .where(TENANT_SUBSCRIPTION.CANCELLED_AT.isNull)
            .and(TENANT_SUBSCRIPTION.EFFECTIVE_FROM.le(at.atUtc()))
            .orderBy(TENANT_SUBSCRIPTION.EFFECTIVE_FROM.desc())
            .limit(1)
            .fetchOne(::toSubscription)

    /** Every subscription started by [at] and not cancelled, in no order. */
    fun startedBy(at: Instant): List<Subscription> =
        dsl
            .selectFrom(TENANT_SUBSCRIPTION)
            .where(TENANT_SUBSCRIPTION.CANCELLED_AT.isNull)
            .and(TENANT_SUBSCRIPTION.EFFECTIVE_FROM.le(at.atUtc()))
            .fetch(::toSubscription)

    /** The move due to start after [at], if one is waiting: a change starts no later than renewal. */
    fun startingAfter(at: Instant): Subscription? =
        dsl
            .selectFrom(TENANT_SUBSCRIPTION)
            .where(TENANT_SUBSCRIPTION.CANCELLED_AT.isNull)
            .and(TENANT_SUBSCRIPTION.EFFECTIVE_FROM.gt(at.atUtc()))
            .orderBy(TENANT_SUBSCRIPTION.EFFECTIVE_FROM)
            .limit(1)
            .fetchOne(::toSubscription)

    /** Whether the tenant has ever been put on a plan. */
    fun any(): Boolean = dsl.fetchExists(selectOne().from(TENANT_SUBSCRIPTION).where(TENANT_SUBSCRIPTION.CANCELLED_AT.isNull))

    fun insert(
        subscription: Subscription,
        at: Instant,
        by: UUID?,
    ) {
        dsl
            .insertInto(TENANT_SUBSCRIPTION)
            .set(TENANT_SUBSCRIPTION.ID, subscription.id)
            .set(TENANT_SUBSCRIPTION.TENANT_ID, TenantContext.current().value)
            .set(TENANT_SUBSCRIPTION.PLAN_CODE, subscription.plan)
            .set(TENANT_SUBSCRIPTION.PLAN_VERSION, subscription.version)
            .set(TENANT_SUBSCRIPTION.EFFECTIVE_FROM, subscription.effectiveFrom.atUtc())
            .set(TENANT_SUBSCRIPTION.RENEWS_ON, subscription.renewsOn)
            .set(TENANT_SUBSCRIPTION.CREATED_AT, at.atUtc())
            .set(TENANT_SUBSCRIPTION.CREATED_BY, by)
            .execute()
    }

    /** Cancels the changes due to start after [at], and returns their IDs. */
    fun cancelStartingAfter(at: Instant): List<UUID> =
        dsl
            .update(TENANT_SUBSCRIPTION)
            .set(TENANT_SUBSCRIPTION.CANCELLED_AT, at.atUtc())
            .where(TENANT_SUBSCRIPTION.CANCELLED_AT.isNull)
            .and(TENANT_SUBSCRIPTION.EFFECTIVE_FROM.gt(at.atUtc()))
            .returningResult(TENANT_SUBSCRIPTION.ID)
            .fetch(TENANT_SUBSCRIPTION.ID)
            .filterNotNull()

    private fun toSubscription(record: TenantSubscriptionRecord): Subscription =
        Subscription(
            id = record.id,
            plan = record.planCode,
            version = record.planVersion,
            effectiveFrom = record.effectiveFrom.toInstant(),
            renewsOn = record.renewsOn,
        )
}

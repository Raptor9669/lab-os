package com.labos.saas.internal.db

import com.labos.platform.TenantContext
import com.labos.platform.atUtc
import com.labos.saas.internal.db.jooq.Tables.ENTITLEMENT_OVERRIDE
import org.jooq.DSLContext
import org.springframework.stereotype.Repository
import java.time.Instant
import java.util.UUID

/**
 * A change to one lab's entitlements, from a contract or a paid add-on (guide §22.4): a feature
 * [included] or left out, or a limit set to [limit] (null for none).
 */
internal data class EntitlementOverride(
    val id: UUID,
    val entitlement: String,
    val included: Boolean?,
    val limit: Long?,
    val reason: String,
    val effectiveFrom: Instant,
    val effectiveUntil: Instant?,
) {
    val isFeature: Boolean get() = included != null
}

/** The current tenant's overrides. Row-level security limits every query to that tenant. */
@Repository
internal class EntitlementOverrideRepository(
    private val dsl: DSLContext,
) {
    /** The overrides in force at [at], the earliest-starting first, so that later ones win. */
    fun inForceAt(at: Instant): List<EntitlementOverride> =
        dsl
            .selectFrom(ENTITLEMENT_OVERRIDE)
            .where(ENTITLEMENT_OVERRIDE.EFFECTIVE_FROM.le(at.atUtc()))
            .and(ENTITLEMENT_OVERRIDE.EFFECTIVE_UNTIL.isNull.or(ENTITLEMENT_OVERRIDE.EFFECTIVE_UNTIL.gt(at.atUtc())))
            // IDs are UUIDv7, so they break a tie in the order the overrides were made.
            .orderBy(ENTITLEMENT_OVERRIDE.EFFECTIVE_FROM, ENTITLEMENT_OVERRIDE.ID)
            .fetch { record ->
                EntitlementOverride(
                    id = record.id,
                    entitlement = record.entitlement,
                    included = record.included,
                    limit = record.limitValue,
                    reason = record.reason,
                    effectiveFrom = record.effectiveFrom.toInstant(),
                    effectiveUntil = record.effectiveUntil?.toInstant(),
                )
            }

    /** The features an override started by [at] has included, whether or not it is still in force. */
    fun featuresAddedBy(at: Instant): List<String> =
        dsl
            .selectDistinct(ENTITLEMENT_OVERRIDE.ENTITLEMENT)
            .from(ENTITLEMENT_OVERRIDE)
            .where(ENTITLEMENT_OVERRIDE.INCLUDED.isTrue)
            .and(ENTITLEMENT_OVERRIDE.EFFECTIVE_FROM.le(at.atUtc()))
            .fetch(ENTITLEMENT_OVERRIDE.ENTITLEMENT)

    /** Ends override [id] at [at], if it is still in force; false if not. */
    fun end(
        id: UUID,
        at: Instant,
    ): Boolean =
        dsl
            .update(ENTITLEMENT_OVERRIDE)
            .set(ENTITLEMENT_OVERRIDE.EFFECTIVE_UNTIL, at.atUtc())
            .where(ENTITLEMENT_OVERRIDE.ID.eq(id), ENTITLEMENT_OVERRIDE.EFFECTIVE_FROM.lt(at.atUtc()))
            .and(ENTITLEMENT_OVERRIDE.EFFECTIVE_UNTIL.isNull.or(ENTITLEMENT_OVERRIDE.EFFECTIVE_UNTIL.gt(at.atUtc())))
            .execute() == 1

    fun insert(
        override: EntitlementOverride,
        at: Instant,
        by: UUID?,
    ) {
        dsl
            .insertInto(ENTITLEMENT_OVERRIDE)
            .set(ENTITLEMENT_OVERRIDE.ID, override.id)
            .set(ENTITLEMENT_OVERRIDE.TENANT_ID, TenantContext.current().value)
            .set(ENTITLEMENT_OVERRIDE.ENTITLEMENT, override.entitlement)
            .set(ENTITLEMENT_OVERRIDE.KIND, if (override.isFeature) FEATURE else LIMIT)
            .set(ENTITLEMENT_OVERRIDE.INCLUDED, override.included)
            .set(ENTITLEMENT_OVERRIDE.LIMIT_VALUE, override.limit)
            .set(ENTITLEMENT_OVERRIDE.REASON, override.reason)
            .set(ENTITLEMENT_OVERRIDE.EFFECTIVE_FROM, override.effectiveFrom.atUtc())
            .set(ENTITLEMENT_OVERRIDE.EFFECTIVE_UNTIL, override.effectiveUntil?.atUtc())
            .set(ENTITLEMENT_OVERRIDE.CREATED_AT, at.atUtc())
            .set(ENTITLEMENT_OVERRIDE.CREATED_BY, by)
            .execute()
    }

    private companion object {
        const val FEATURE = "feature"
        const val LIMIT = "limit"
    }
}

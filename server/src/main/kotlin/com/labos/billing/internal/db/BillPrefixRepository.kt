package com.labos.billing.internal.db

import com.labos.billing.internal.db.jooq.Tables.BILL_PREFIX
import com.labos.billing.internal.domain.BillPrefix
import com.labos.platform.SiteId
import com.labos.platform.TenantContext
import com.labos.platform.UserId
import com.labos.platform.atUtc
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import java.time.Instant

/** The prefixes the current lab's sites bill under, once set or taken from a site's code. */
@Repository
internal class BillPrefixRepository(
    private val dsl: DSLContext,
) {
    /**
     * Holds the lab's prefixes still until the transaction ends, so two sites can't both take one.
     * Take it after the site's lock, never before, so two transactions never wait on each other.
     */
    fun lockPrefixes() {
        dsl
            .select(
                DSL.field(
                    "pg_advisory_xact_lock(hashtextextended({0}, 0))",
                    Any::class.java,
                    "billing.prefixes:${TenantContext.current()}",
                ),
            )
            .fetch()
    }

    fun all(): Map<SiteId, BillPrefix> =
        dsl.selectFrom(BILL_PREFIX).fetch().associate { SiteId(it.siteId) to BillPrefix.stored(it.prefix) }

    fun find(site: SiteId): BillPrefix? =
        dsl
            .select(BILL_PREFIX.PREFIX)
            .from(BILL_PREFIX)
            .where(BILL_PREFIX.SITE_ID.eq(site.value))
            .fetchOne(BILL_PREFIX.PREFIX)
            ?.let(BillPrefix::stored)

    /** The site that holds [prefix], if any. */
    fun siteWith(prefix: BillPrefix): SiteId? =
        dsl
            .select(BILL_PREFIX.SITE_ID)
            .from(BILL_PREFIX)
            .where(BILL_PREFIX.PREFIX.eq(prefix.value))
            .fetchOne(BILL_PREFIX.SITE_ID)
            ?.let(::SiteId)

    /** Gives [site] [prefix], in place of any it had. */
    fun save(
        site: SiteId,
        prefix: BillPrefix,
        at: Instant,
        by: UserId?,
    ) {
        dsl
            .insertInto(BILL_PREFIX)
            .set(BILL_PREFIX.TENANT_ID, TenantContext.current().value)
            .set(BILL_PREFIX.SITE_ID, site.value)
            .set(BILL_PREFIX.PREFIX, prefix.value)
            .set(BILL_PREFIX.SET_AT, at.atUtc())
            .set(BILL_PREFIX.SET_BY, by?.value)
            .onConflict(BILL_PREFIX.TENANT_ID, BILL_PREFIX.SITE_ID)
            .doUpdate()
            .set(BILL_PREFIX.PREFIX, prefix.value)
            .set(BILL_PREFIX.SET_AT, at.atUtc())
            .set(BILL_PREFIX.SET_BY, by?.value)
            .execute()
    }
}

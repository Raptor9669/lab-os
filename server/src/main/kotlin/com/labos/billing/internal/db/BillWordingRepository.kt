package com.labos.billing.internal.db

import com.labos.billing.internal.db.jooq.Tables.BILL_WORDING
import com.labos.billing.internal.domain.BillWording
import com.labos.platform.SiteId
import com.labos.platform.TenantContext
import com.labos.platform.UserId
import com.labos.platform.atUtc
import org.jooq.DSLContext
import org.springframework.stereotype.Repository
import java.time.Instant

/** What the bills of the current lab's sites say besides (ADR-135). */
@Repository
internal class BillWordingRepository(
    private val dsl: DSLContext,
) {
    /** Each site's wording; one whose wording was never set isn't in it. */
    fun all(): Map<SiteId, BillWording> =
        dsl.selectFrom(BILL_WORDING).fetch().associate { SiteId(it.siteId) to BillWording(it.sacCode, it.statement) }

    fun find(site: SiteId): BillWording =
        dsl
            .selectFrom(BILL_WORDING)
            .where(BILL_WORDING.SITE_ID.eq(site.value))
            .fetchOne()
            ?.let { BillWording(it.sacCode, it.statement) } ?: BillWording()

    /** Gives [site]'s bills [wording], in place of any they had. */
    fun save(
        site: SiteId,
        wording: BillWording,
        at: Instant,
        by: UserId?,
    ) {
        dsl
            .insertInto(BILL_WORDING)
            .set(BILL_WORDING.TENANT_ID, TenantContext.current().value)
            .set(BILL_WORDING.SITE_ID, site.value)
            .set(BILL_WORDING.SAC_CODE, wording.sacCode)
            .set(BILL_WORDING.STATEMENT, wording.statement)
            .set(BILL_WORDING.SET_AT, at.atUtc())
            .set(BILL_WORDING.SET_BY, by?.value)
            .onConflict(BILL_WORDING.TENANT_ID, BILL_WORDING.SITE_ID)
            .doUpdate()
            .set(BILL_WORDING.SAC_CODE, wording.sacCode)
            .set(BILL_WORDING.STATEMENT, wording.statement)
            .set(BILL_WORDING.SET_AT, at.atUtc())
            .set(BILL_WORDING.SET_BY, by?.value)
            .execute()
    }
}

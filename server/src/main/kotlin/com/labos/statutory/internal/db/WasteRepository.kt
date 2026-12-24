package com.labos.statutory.internal.db

import com.labos.platform.SiteId
import com.labos.platform.TenantContext
import com.labos.platform.UserId
import com.labos.platform.atUtc
import com.labos.statutory.internal.db.jooq.Tables.WASTE_BAG
import com.labos.statutory.internal.db.jooq.Tables.WASTE_HANDOVER
import com.labos.statutory.internal.db.jooq.tables.records.WasteBagRecord
import com.labos.statutory.internal.db.jooq.tables.records.WasteHandoverRecord
import com.labos.statutory.internal.domain.ClosedBag
import com.labos.statutory.internal.domain.HandoverForm
import com.labos.statutory.internal.domain.Pretreatment
import com.labos.statutory.internal.domain.RegisterPeriod
import com.labos.statutory.internal.domain.WasteBag
import com.labos.statutory.internal.domain.WasteCategory
import com.labos.statutory.internal.domain.WasteHandover
import com.labos.statutory.internal.domain.WasteRegister
import org.jooq.DSLContext
import org.springframework.stereotype.Repository
import java.util.UUID

/** The current lab's biomedical-waste register (ADR-109). */
@Repository
internal class WasteRepository(
    private val dsl: DSLContext,
) {
    /** Adds [bag], unless a bag with its bar code is on the register already; whether it did. */
    fun insertIfNew(bag: WasteBag): Boolean =
        dsl
            .insertInto(WASTE_BAG)
            .set(WASTE_BAG.ID, bag.id)
            .set(WASTE_BAG.TENANT_ID, TenantContext.current().value)
            .set(WASTE_BAG.SITE_ID, bag.siteId.value)
            .set(WASTE_BAG.BARCODE, bag.closed.barcode)
            .set(WASTE_BAG.CATEGORY, bag.closed.category.code)
            .set(WASTE_BAG.WEIGHT_GRAMS, bag.closed.weightGrams)
            .set(WASTE_BAG.PRETREATMENT, bag.closed.pretreatment.code)
            .set(WASTE_BAG.CLOSED_AT, bag.closedAt.atUtc())
            .set(WASTE_BAG.CLOSED_BY, bag.closedBy.value)
            .onConflictDoNothing()
            .execute() == 1

    fun lock(id: UUID): WasteBag? = dsl.selectFrom(WASTE_BAG).where(WASTE_BAG.ID.eq(id)).forUpdate().fetchOne(::toBag)

    /** Of [ids], the lab's bags, locked in one order so that two handovers can't wait for each other. */
    fun lockAll(ids: Set<UUID>): List<WasteBag> =
        dsl
            .selectFrom(WASTE_BAG)
            .where(WASTE_BAG.ID.`in`(ids))
            .orderBy(WASTE_BAG.ID)
            .forUpdate()
            .fetch(::toBag)

    /** The bags waiting at [site], the longest first, at most [limit]. */
    fun waiting(
        site: SiteId,
        limit: Int,
    ): List<WasteBag> =
        dsl
            .selectFrom(WASTE_BAG)
            .where(WASTE_BAG.SITE_ID.eq(site.value), WASTE_BAG.HANDOVER_ID.isNull, WASTE_BAG.STRUCK_AT.isNull)
            .orderBy(WASTE_BAG.CLOSED_AT, WASTE_BAG.ID)
            .limit(limit)
            .fetch(::toBag)

    /** Records locked [bag]'s strike-out. */
    fun strikeOut(bag: WasteBag) {
        val struckOut = checkNotNull(bag.struckOut) { "The bag isn't struck out" }
        dsl
            .update(WASTE_BAG)
            .set(WASTE_BAG.STRUCK_AT, struckOut.at.atUtc())
            .set(WASTE_BAG.STRUCK_BY, struckOut.by.value)
            .set(WASTE_BAG.STRUCK_REASON, struckOut.reason)
            .set(WASTE_BAG.VERSION, bag.version)
            .where(WASTE_BAG.ID.eq(bag.id))
            .execute()
    }

    /** Records [handover] of the locked [bags]. */
    fun handOver(
        handover: WasteHandover,
        bags: Set<UUID>,
    ) {
        dsl
            .insertInto(WASTE_HANDOVER)
            .set(WASTE_HANDOVER.ID, handover.id)
            .set(WASTE_HANDOVER.TENANT_ID, TenantContext.current().value)
            .set(WASTE_HANDOVER.SITE_ID, handover.siteId.value)
            .set(WASTE_HANDOVER.FACILITY, handover.form.facility)
            .set(WASTE_HANDOVER.VEHICLE_NUMBER, handover.form.vehicleNumber)
            .set(WASTE_HANDOVER.COLLECTOR_NAME, handover.form.collectorName)
            .set(WASTE_HANDOVER.RECEIPT_NUMBER, handover.form.receiptNumber)
            .set(WASTE_HANDOVER.HANDED_OVER_AT, handover.at.atUtc())
            .set(WASTE_HANDOVER.HANDED_OVER_BY, handover.by.value)
            .execute()
        dsl
            .update(WASTE_BAG)
            .set(WASTE_BAG.HANDOVER_ID, handover.id)
            .set(WASTE_BAG.VERSION, WASTE_BAG.VERSION.plus(1))
            .where(WASTE_BAG.ID.`in`(bags))
            .execute()
    }

    /** [site]'s register over [period], in the order things happened. */
    fun register(
        site: SiteId,
        period: RegisterPeriod,
    ): WasteRegister {
        val bags =
            dsl
                .selectFrom(WASTE_BAG)
                .where(
                    WASTE_BAG.SITE_ID.eq(site.value),
                    WASTE_BAG.CLOSED_AT.ge(period.start.atUtc()),
                    WASTE_BAG.CLOSED_AT.lt(period.end.atUtc()),
                ).orderBy(WASTE_BAG.CLOSED_AT, WASTE_BAG.ID)
                .fetch(::toBag)
        val madeInPeriod =
            WASTE_HANDOVER.HANDED_OVER_AT.ge(period.start.atUtc()).and(WASTE_HANDOVER.HANDED_OVER_AT.lt(period.end.atUtc()))
        val handovers =
            dsl
                .selectFrom(WASTE_HANDOVER)
                .where(WASTE_HANDOVER.SITE_ID.eq(site.value), madeInPeriod.or(WASTE_HANDOVER.ID.`in`(bags.mapNotNull { it.handoverId })))
                .orderBy(WASTE_HANDOVER.HANDED_OVER_AT, WASTE_HANDOVER.ID)
                .fetch(::toHandover)
        return WasteRegister(bags, handovers)
    }

    private fun toBag(record: WasteBagRecord): WasteBag =
        WasteBag(
            id = record.id,
            siteId = SiteId(record.siteId),
            closed =
                ClosedBag(
                    barcode = record.barcode,
                    category = WasteCategory.fromCode(record.category),
                    weightGrams = record.weightGrams,
                    pretreatment = Pretreatment.fromCode(record.pretreatment),
                ),
            closedAt = record.closedAt.toInstant(),
            closedBy = UserId(record.closedBy),
            handoverId = record.handoverId,
            struckOut =
                record.struckAt?.let {
                    WasteBag.StruckOut(checkNotNull(record.struckReason), it.toInstant(), UserId(checkNotNull(record.struckBy)))
                },
            version = record.version,
        )

    private fun toHandover(record: WasteHandoverRecord): WasteHandover =
        WasteHandover(
            id = record.id,
            siteId = SiteId(record.siteId),
            form = HandoverForm(record.facility, record.vehicleNumber, record.collectorName, record.receiptNumber),
            at = record.handedOverAt.toInstant(),
            by = UserId(record.handedOverBy),
        )
}

package com.labos.billing.internal.db

import com.labos.billing.DiscountId
import com.labos.billing.internal.db.jooq.Tables.DISCOUNT
import com.labos.billing.internal.db.jooq.tables.records.DiscountRecord
import com.labos.billing.internal.domain.Discount
import com.labos.billing.internal.domain.DiscountStatus
import com.labos.orders.VisitId
import com.labos.platform.Paise
import com.labos.platform.SiteId
import com.labos.platform.StaleVersion
import com.labos.platform.TenantContext
import com.labos.platform.UserId
import com.labos.platform.atUtc
import org.jooq.DSLContext
import org.springframework.stereotype.Repository

/** The current lab's visits' discounts (ADR-053). */
@Repository
internal class DiscountRepository(
    private val dsl: DSLContext,
) {
    fun insert(discount: Discount) {
        dsl
            .insertInto(DISCOUNT)
            .set(DISCOUNT.ID, discount.id.value)
            .set(DISCOUNT.TENANT_ID, TenantContext.current().value)
            .set(DISCOUNT.VISIT_ID, discount.visitId.value)
            .set(DISCOUNT.VISIT_NUMBER, discount.visitNumber)
            .set(DISCOUNT.SITE_ID, discount.siteId.value)
            .set(DISCOUNT.SUBTOTAL_PAISE, discount.subtotal.value)
            .set(DISCOUNT.PERCENT, discount.percent?.toShort())
            .set(DISCOUNT.AMOUNT_PAISE, discount.amount.value)
            .set(DISCOUNT.REASON, discount.reason)
            .set(DISCOUNT.STATUS, discount.status.code)
            .set(DISCOUNT.REQUESTED_AT, discount.requestedAt.atUtc())
            .set(DISCOUNT.REQUESTED_BY, discount.requestedBy.value)
            .set(DISCOUNT.DECIDED_AT, discount.decidedAt?.atUtc())
            .set(DISCOUNT.DECIDED_BY, discount.decidedBy?.value)
            .set(DISCOUNT.VERSION, discount.version)
            .execute()
    }

    /** Saves [discount]'s decision, unless another came first: then it is refused as stale. */
    fun decide(discount: Discount) {
        val updated =
            dsl
                .update(DISCOUNT)
                .set(DISCOUNT.STATUS, discount.status.code)
                .set(DISCOUNT.DECIDED_AT, discount.decidedAt?.atUtc())
                .set(DISCOUNT.DECIDED_BY, discount.decidedBy?.value)
                .set(DISCOUNT.NOTE, discount.note)
                .set(DISCOUNT.VERSION, discount.version)
                .where(DISCOUNT.ID.eq(discount.id.value))
                .and(DISCOUNT.VERSION.eq(discount.version - 1))
                .execute()
        if (updated == 0) throw StaleVersion()
    }

    fun find(id: DiscountId): Discount? = dsl.selectFrom(DISCOUNT).where(DISCOUNT.ID.eq(id.value)).fetchOne()?.let(::toDiscount)

    /** [visit]'s discount that waits or is approved, if it has one. */
    fun live(visit: VisitId): Discount? =
        dsl
            .selectFrom(DISCOUNT)
            .where(DISCOUNT.VISIT_ID.eq(visit.value))
            .and(DISCOUNT.STATUS.`in`(DiscountStatus.PENDING.code, DiscountStatus.APPROVED.code))
            .fetchOne()
            ?.let(::toDiscount)

    /** Every discount asked for on [visit], newest first. */
    fun ofVisit(visit: VisitId): List<Discount> =
        dsl
            .selectFrom(DISCOUNT)
            .where(DISCOUNT.VISIT_ID.eq(visit.value))
            .orderBy(DISCOUNT.REQUESTED_AT.desc(), DISCOUNT.ID.desc())
            .fetch(::toDiscount)

    /** Every discount waiting for approval, oldest first. */
    fun pending(): List<Discount> =
        dsl
            .selectFrom(DISCOUNT)
            .where(DISCOUNT.STATUS.eq(DiscountStatus.PENDING.code))
            .orderBy(DISCOUNT.REQUESTED_AT, DISCOUNT.ID)
            .fetch(::toDiscount)

    private fun toDiscount(record: DiscountRecord): Discount =
        Discount(
            id = DiscountId(record.id),
            visitId = VisitId(record.visitId),
            visitNumber = record.visitNumber,
            siteId = SiteId(record.siteId),
            subtotal = Paise(record.subtotalPaise),
            percent = record.percent?.toInt(),
            amount = Paise(record.amountPaise),
            reason = record.reason,
            status = DiscountStatus.fromCode(record.status),
            requestedAt = record.requestedAt.toInstant(),
            requestedBy = UserId(record.requestedBy),
            decidedAt = record.decidedAt?.toInstant(),
            decidedBy = record.decidedBy?.let(::UserId),
            note = record.note,
            version = record.version,
        )
}

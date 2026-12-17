package com.labos.billing.internal.db

import com.labos.billing.DayCloseId
import com.labos.billing.internal.db.jooq.Tables.ADVANCE
import com.labos.billing.internal.db.jooq.Tables.BILL
import com.labos.billing.internal.db.jooq.Tables.BILL_DUE
import com.labos.billing.internal.db.jooq.Tables.DAY_CLOSE
import com.labos.billing.internal.db.jooq.Tables.PAYMENT
import com.labos.billing.internal.db.jooq.Tables.REFUND
import com.labos.billing.internal.db.jooq.tables.records.DayCloseRecord
import com.labos.billing.internal.domain.DayClose
import com.labos.billing.internal.domain.DayTakings
import com.labos.billing.internal.domain.PaymentMethod
import com.labos.billing.internal.domain.RefundStatus
import com.labos.platform.Paise
import com.labos.platform.SiteId
import com.labos.platform.TenantContext
import com.labos.platform.UserId
import com.labos.platform.atUtc
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate

/** The current lab's day-end closes, and what the records hold of each person's money in a day (ADR-056). */
@Repository
internal class DayCloseRepository(
    private val dsl: DSLContext,
) {
    fun insert(close: DayClose) {
        val takings = close.takings
        dsl
            .insertInto(DAY_CLOSE)
            .set(DAY_CLOSE.ID, close.id.value)
            .set(DAY_CLOSE.TENANT_ID, TenantContext.current().value)
            .set(DAY_CLOSE.SITE_ID, close.siteId.value)
            .set(DAY_CLOSE.USER_ID, close.userId.value)
            .set(DAY_CLOSE.BUSINESS_DATE, close.date)
            .set(DAY_CLOSE.CASH_IN_PAISE, takings.cashIn.value)
            .set(DAY_CLOSE.CASH_OUT_PAISE, takings.cashOut.value)
            .set(DAY_CLOSE.UPI_IN_PAISE, takings.upiIn.value)
            .set(DAY_CLOSE.UPI_OUT_PAISE, takings.upiOut.value)
            .set(DAY_CLOSE.COUNTED_CASH_PAISE, close.countedCash.value)
            .set(DAY_CLOSE.COUNTED_UPI_PAISE, close.countedUpi.value)
            .set(DAY_CLOSE.BILLS_COUNT, takings.billsCount)
            .set(DAY_CLOSE.BILLED_PAISE, takings.billed.value)
            .set(DAY_CLOSE.DISCOUNTS_PAISE, takings.discounts.value)
            .set(DAY_CLOSE.DUES_PAISE, takings.dues.value)
            .set(DAY_CLOSE.FROM_ADVANCES_PAISE, takings.fromAdvances.value)
            .set(DAY_CLOSE.REFUNDS_COUNT, takings.refundsCount)
            .set(DAY_CLOSE.REASON, close.reason)
            .set(DAY_CLOSE.CLOSED_AT, close.closedAt.atUtc())
            .execute()
    }

    /** [user]'s close of [date] at [site], if they made it. */
    fun find(
        site: SiteId,
        user: UserId,
        date: LocalDate,
    ): DayClose? =
        dsl
            .selectFrom(DAY_CLOSE)
            .where(DAY_CLOSE.SITE_ID.eq(site.value))
            .and(DAY_CLOSE.USER_ID.eq(user.value))
            .and(DAY_CLOSE.BUSINESS_DATE.eq(date))
            .fetchOne()
            ?.let(::toClose)

    /** The closes of [date] at [sites], earliest first. */
    fun ofDay(
        sites: Collection<SiteId>,
        date: LocalDate,
    ): List<DayClose> =
        dsl
            .selectFrom(DAY_CLOSE)
            .where(DAY_CLOSE.SITE_ID.`in`(sites.map { it.value }))
            .and(DAY_CLOSE.BUSINESS_DATE.eq(date))
            .orderBy(DAY_CLOSE.CLOSED_AT, DAY_CLOSE.ID)
            .fetch(::toClose)

    /** Who took or gave back money, or issued a bill, at [site] from [from] until [until]. */
    fun active(
        site: SiteId,
        from: Instant,
        until: Instant,
    ): Set<UserId> {
        val start = from.atUtc()
        val end = until.atUtc()
        val payers =
            dsl
                .selectDistinct(PAYMENT.RECEIVED_BY)
                .from(PAYMENT)
                .join(BILL)
                .on(BILL.ID.eq(PAYMENT.BILL_ID))
                .where(BILL.SITE_ID.eq(site.value), PAYMENT.RECEIVED_AT.ge(start), PAYMENT.RECEIVED_AT.lt(end))
        val advancers =
            dsl
                .selectDistinct(ADVANCE.RECEIVED_BY)
                .from(ADVANCE)
                .where(ADVANCE.SITE_ID.eq(site.value), ADVANCE.RECEIVED_AT.ge(start), ADVANCE.RECEIVED_AT.lt(end))
        val billers =
            dsl
                .selectDistinct(BILL.ISSUED_BY)
                .from(BILL)
                .where(BILL.SITE_ID.eq(site.value), BILL.ISSUED_AT.ge(start), BILL.ISSUED_AT.lt(end))
        val refunders =
            dsl
                .selectDistinct(REFUND.REQUESTED_BY)
                .from(REFUND)
                .where(
                    REFUND.SITE_ID.eq(site.value),
                    REFUND.STATUS.eq(RefundStatus.ISSUED.code),
                    REFUND.DECIDED_AT.ge(start),
                    REFUND.DECIDED_AT.lt(end),
                )
        return payers
            .union(advancers)
            .union(billers)
            .union(refunders)
            .fetch { it.value1() }
            .filterNotNull()
            .map(::UserId)
            .toSet()
    }

    /** What the records hold of [user]'s money at [site] from [from] until [until]. */
    fun takings(
        site: SiteId,
        user: UserId,
        from: Instant,
        until: Instant,
    ): DayTakings {
        val start = from.atUtc()
        val end = until.atUtc()
        val paid =
            dsl
                .select(PAYMENT.METHOD, DSL.sum(PAYMENT.AMOUNT_PAISE))
                .from(PAYMENT)
                .join(BILL)
                .on(BILL.ID.eq(PAYMENT.BILL_ID))
                .where(BILL.SITE_ID.eq(site.value), PAYMENT.RECEIVED_BY.eq(user.value))
                .and(PAYMENT.RECEIVED_AT.ge(start)).and(PAYMENT.RECEIVED_AT.lt(end))
                .groupBy(PAYMENT.METHOD)
                .fetchMap({ PaymentMethod.fromCode(it.value1()) }, { paise(it.value2()) })
        val advanced =
            dsl
                .select(ADVANCE.METHOD, DSL.sum(ADVANCE.AMOUNT_PAISE))
                .from(ADVANCE)
                .where(ADVANCE.SITE_ID.eq(site.value), ADVANCE.RECEIVED_BY.eq(user.value))
                .and(ADVANCE.RECEIVED_AT.ge(start)).and(ADVANCE.RECEIVED_AT.lt(end))
                .groupBy(ADVANCE.METHOD)
                .fetchMap({ PaymentMethod.fromCode(it.value1()) }, { paise(it.value2()) })
        val refunded =
            dsl
                .select(REFUND.METHOD, DSL.sum(REFUND.AMOUNT_PAISE), DSL.count())
                .from(REFUND)
                .where(REFUND.SITE_ID.eq(site.value), REFUND.REQUESTED_BY.eq(user.value))
                .and(REFUND.STATUS.eq(RefundStatus.ISSUED.code))
                .and(REFUND.DECIDED_AT.ge(start)).and(REFUND.DECIDED_AT.lt(end))
                .groupBy(REFUND.METHOD)
                .fetch()
        val refundedBy = refunded.filter { it.value1() != null }.associate { PaymentMethod.fromCode(it.value1()) to paise(it.value2()) }
        val billed =
            dsl
                .select(
                    DSL.count(),
                    DSL.sum(BILL.TOTAL_PAISE),
                    DSL.sum(DSL.coalesce(BILL.DISCOUNT_PAISE, 0L)),
                    DSL.sum(DSL.coalesce(BILL_DUE.DUE_PAISE, 0L)),
                ).from(BILL)
                .leftJoin(BILL_DUE)
                .on(BILL_DUE.BILL_ID.eq(BILL.ID))
                .where(BILL.SITE_ID.eq(site.value), BILL.ISSUED_BY.eq(user.value))
                .and(BILL.ISSUED_AT.ge(start)).and(BILL.ISSUED_AT.lt(end))
                .fetchSingle()
        return DayTakings(
            cashIn = paid.of(PaymentMethod.CASH) + advanced.of(PaymentMethod.CASH),
            cashOut = refundedBy.of(PaymentMethod.CASH),
            upiIn = paid.of(PaymentMethod.UPI) + advanced.of(PaymentMethod.UPI),
            upiOut = refundedBy.of(PaymentMethod.UPI),
            billsCount = billed.value1(),
            billed = paise(billed.value2()),
            discounts = paise(billed.value3()),
            dues = paise(billed.value4()),
            fromAdvances = paid.of(PaymentMethod.ADVANCE),
            refundsCount = refunded.sumOf { it.value3() },
        )
    }

    private fun Map<PaymentMethod, Paise>.of(method: PaymentMethod): Paise = this[method] ?: Paise.ZERO

    private fun paise(sum: BigDecimal?): Paise = Paise(sum?.longValueExact() ?: 0L)

    private fun toClose(record: DayCloseRecord): DayClose =
        DayClose(
            id = DayCloseId(record.id),
            siteId = SiteId(record.siteId),
            userId = UserId(record.userId),
            date = record.businessDate,
            takings =
                DayTakings(
                    cashIn = Paise(record.cashInPaise),
                    cashOut = Paise(record.cashOutPaise),
                    upiIn = Paise(record.upiInPaise),
                    upiOut = Paise(record.upiOutPaise),
                    billsCount = record.billsCount,
                    billed = Paise(record.billedPaise),
                    discounts = Paise(record.discountsPaise),
                    dues = Paise(record.duesPaise),
                    fromAdvances = Paise(record.fromAdvancesPaise),
                    refundsCount = record.refundsCount,
                ),
            countedCash = Paise(record.countedCashPaise),
            countedUpi = Paise(record.countedUpiPaise),
            reason = record.reason,
            closedAt = record.closedAt.toInstant(),
        )
}

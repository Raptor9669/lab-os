package com.labos.billing.internal.db

import com.labos.billing.AdvanceId
import com.labos.billing.BillId
import com.labos.billing.PaymentId
import com.labos.billing.RefundId
import com.labos.billing.internal.db.jooq.Tables.REFUND
import com.labos.billing.internal.db.jooq.Tables.REFUND_SERIES
import com.labos.billing.internal.db.jooq.tables.records.RefundRecord
import com.labos.billing.internal.domain.FinancialYear
import com.labos.billing.internal.domain.PaymentMethod
import com.labos.billing.internal.domain.Refund
import com.labos.billing.internal.domain.RefundKind
import com.labos.billing.internal.domain.RefundStatus
import com.labos.identity.PatientId
import com.labos.platform.Paise
import com.labos.platform.SiteId
import com.labos.platform.StaleVersion
import com.labos.platform.TenantContext
import com.labos.platform.UserId
import com.labos.platform.atUtc
import org.jooq.Condition
import org.jooq.DSLContext
import org.jooq.Field
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import java.util.UUID

/** The current lab's refunds and their receipt series (ADR-055). */
@Repository
internal class RefundRepository(
    private val dsl: DSLContext,
) {
    /**
     * The next refund of [year] at [site], from 1. It locks the site's series for the year until the
     * transaction ends, so no two refunds share a number and one rolled back leaves no gap.
     */
    fun nextNumber(
        site: SiteId,
        year: FinancialYear,
    ): Int =
        dsl
            .insertInto(REFUND_SERIES)
            .set(REFUND_SERIES.TENANT_ID, TenantContext.current().value)
            .set(REFUND_SERIES.SITE_ID, site.value)
            .set(REFUND_SERIES.FINANCIAL_YEAR, year.startYear.toShort())
            .set(REFUND_SERIES.LAST_VALUE, 1)
            .onConflict(REFUND_SERIES.TENANT_ID, REFUND_SERIES.SITE_ID, REFUND_SERIES.FINANCIAL_YEAR)
            .doUpdate()
            .set(REFUND_SERIES.LAST_VALUE, REFUND_SERIES.LAST_VALUE.plus(1))
            .returning(REFUND_SERIES.LAST_VALUE)
            .fetchSingle()
            .lastValue

    fun insert(refund: Refund) {
        dsl
            .insertInto(REFUND)
            .set(REFUND.ID, refund.id.value)
            .set(REFUND.TENANT_ID, TenantContext.current().value)
            .set(REFUND.SITE_ID, refund.siteId.value)
            .set(REFUND.PATIENT_ID, refund.patientId.value)
            .set(REFUND.BILL_ID, refund.billId?.value)
            .set(REFUND.ADVANCE_ID, refund.advanceId?.value)
            .set(REFUND.KIND, refund.kind.code)
            .set(REFUND.PAYMENT_ID, refund.paymentId?.value)
            .set(REFUND.COUNTS_FOR, refund.countsFor.value)
            .set(REFUND.METHOD, refund.method?.code)
            .set(REFUND.AMOUNT_PAISE, refund.amount.value)
            .set(REFUND.REASON, refund.reason)
            .set(REFUND.STATUS, refund.status.code)
            .set(REFUND.REQUESTED_AT, refund.requestedAt.atUtc())
            .set(REFUND.REQUESTED_BY, refund.requestedBy.value)
            .set(REFUND.VERSION, refund.version)
            .execute()
    }

    /** Saves [refund]'s decision, and its receipt number, unless another came first: then it is refused as stale. */
    fun decide(refund: Refund) {
        val updated =
            dsl
                .update(REFUND)
                .set(REFUND.STATUS, refund.status.code)
                .set(REFUND.DECIDED_AT, refund.decidedAt?.atUtc())
                .set(REFUND.DECIDED_BY, refund.decidedBy?.value)
                .set(REFUND.NOTE, refund.note)
                .set(REFUND.COUNTS_FOR, refund.countsFor.value)
                .set(REFUND.NUMBER, refund.number)
                .set(REFUND.FINANCIAL_YEAR, refund.financialYear?.startYear?.toShort())
                .set(REFUND.VERSION, refund.version)
                .where(REFUND.ID.eq(refund.id.value))
                .and(REFUND.VERSION.eq(refund.version - 1))
                .execute()
        if (updated == 0) throw StaleVersion()
    }

    fun find(id: RefundId): Refund? = dsl.selectFrom(REFUND).where(REFUND.ID.eq(id.value)).fetchOne()?.let(::toRefund)

    /** [bill]'s refunds, newest first. */
    fun ofBill(bill: BillId): List<Refund> = newestFirst(REFUND.BILL_ID.eq(bill.value))

    /** [advance]'s refunds, newest first. */
    fun ofAdvance(advance: AdvanceId): List<Refund> = newestFirst(REFUND.ADVANCE_ID.eq(advance.value))

    /** The refunds waiting, oldest first. */
    fun pending(): List<Refund> =
        dsl
            .selectFrom(REFUND)
            .where(REFUND.STATUS.eq(RefundStatus.PENDING.code))
            .orderBy(REFUND.REQUESTED_AT, REFUND.ID)
            .fetch(::toRefund)

    /** Whether [bill] or [advance] has a refund waiting. */
    fun isWaiting(
        bill: BillId?,
        advance: AdvanceId?,
    ): Boolean =
        dsl.fetchExists(
            REFUND,
            REFUND.STATUS.eq(RefundStatus.PENDING.code).and(
                if (bill != null) REFUND.BILL_ID.eq(bill.value) else REFUND.ADVANCE_ID.eq(advance?.value),
            ),
        )

    /** Whether [bill]'s cancellation waits for approval. */
    fun isCancellationWaiting(bill: BillId): Boolean =
        dsl.fetchExists(
            REFUND,
            REFUND.BILL_ID.eq(bill.value).and(CANCELS).and(REFUND.STATUS.eq(RefundStatus.PENDING.code)),
        )

    /** Which of [bills] are cancelled. */
    fun cancelled(bills: Collection<BillId>): Set<BillId> = cancelled(bills, CANCELS)

    /** Which of [bills] were cancelled to be billed again (ADR-139). */
    fun toBillAgain(bills: Collection<BillId>): Set<BillId> = cancelled(bills, REFUND.KIND.eq(RefundKind.REBILL.code))

    private fun cancelled(
        bills: Collection<BillId>,
        kind: Condition,
    ): Set<BillId> =
        if (bills.isEmpty()) {
            emptySet()
        } else {
            dsl
                .select(REFUND.BILL_ID)
                .from(REFUND)
                .where(REFUND.BILL_ID.`in`(bills.map { it.value }))
                .and(kind)
                .and(REFUND.STATUS.eq(RefundStatus.ISSUED.code))
                .fetch { BillId(it.value1()) }
                .toSet()
        }

    /** What the issued refunds of each of [bills] gave back; one with none isn't in it. */
    fun refunded(bills: Collection<BillId>): Map<BillId, Paise> = issued(bills, GIVES_MONEY)

    /** What the issued credits of each of [bills] took off what is due; one with none isn't in it (ADR-139). */
    fun credited(bills: Collection<BillId>): Map<BillId, Paise> = issued(bills, REFUND.KIND.eq(RefundKind.CREDIT.code))

    private fun issued(
        bills: Collection<BillId>,
        kind: Condition,
    ): Map<BillId, Paise> =
        sums(REFUND.BILL_ID, bills.map { it.value }, kind.and(REFUND.STATUS.eq(RefundStatus.ISSUED.code))).mapKeys { BillId(it.key) }

    /** What each of [advances] has given back or has waiting to; one with neither isn't in it. */
    fun reserved(advances: Collection<AdvanceId>): Map<AdvanceId, Paise> =
        sums(
            REFUND.ADVANCE_ID,
            advances.map { it.value },
            REFUND.STATUS.`in`(RefundStatus.PENDING.code, RefundStatus.ISSUED.code),
        ).mapKeys { AdvanceId(it.key) }

    private fun sums(
        key: Field<UUID?>,
        ids: List<UUID>,
        condition: Condition,
    ): Map<UUID, Paise> =
        if (ids.isEmpty()) {
            emptyMap()
        } else {
            dsl
                .select(key, DSL.sum(REFUND.AMOUNT_PAISE))
                .from(REFUND)
                .where(key.`in`(ids))
                .and(condition)
                .groupBy(key)
                .fetch()
                .associate { (id, sum) -> checkNotNull(id) to Paise(sum.longValueExact()) }
        }

    private fun newestFirst(condition: Condition): List<Refund> =
        dsl
            .selectFrom(REFUND)
            .where(condition)
            .orderBy(REFUND.REQUESTED_AT.desc(), REFUND.ID.desc())
            .fetch(::toRefund)

    private fun toRefund(record: RefundRecord): Refund =
        Refund(
            id = RefundId(record.id),
            siteId = SiteId(record.siteId),
            patientId = PatientId(record.patientId),
            billId = record.billId?.let(::BillId),
            advanceId = record.advanceId?.let(::AdvanceId),
            kind = RefundKind.fromCode(record.kind),
            method = record.method?.let(PaymentMethod::fromCode),
            amount = Paise(record.amountPaise),
            reason = record.reason,
            status = RefundStatus.fromCode(record.status),
            requestedAt = record.requestedAt.toInstant(),
            requestedBy = UserId(record.requestedBy),
            paymentId = record.paymentId?.let(::PaymentId),
            countsFor = UserId(record.countsFor),
            decidedAt = record.decidedAt?.toInstant(),
            decidedBy = record.decidedBy?.let(::UserId),
            note = record.note,
            number = record.number,
            financialYear = record.financialYear?.let { FinancialYear(it.toInt()) },
            version = record.version,
        )

    companion object {
        /** The kinds that cancel their bill, and those the desk hands money back for. */
        val CANCELS: Condition = REFUND.KIND.`in`(RefundKind.entries.filter { it.cancelsBill }.map { it.code })
        val GIVES_MONEY: Condition = REFUND.KIND.`in`(RefundKind.entries.filter { it.givesMoney }.map { it.code })
    }
}

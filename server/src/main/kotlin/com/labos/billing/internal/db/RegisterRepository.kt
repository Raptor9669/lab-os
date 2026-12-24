package com.labos.billing.internal.db

import com.labos.billing.AdvanceId
import com.labos.billing.BillId
import com.labos.billing.internal.db.jooq.Tables.ADVANCE
import com.labos.billing.internal.db.jooq.Tables.BILL
import com.labos.billing.internal.db.jooq.Tables.BILL_DUE
import com.labos.billing.internal.db.jooq.Tables.DISCOUNT
import com.labos.billing.internal.db.jooq.Tables.PAYER_RECEIPT
import com.labos.billing.internal.db.jooq.Tables.PAYMENT
import com.labos.billing.internal.db.jooq.Tables.REFUND
import com.labos.billing.internal.domain.AgeingEntry
import com.labos.billing.internal.domain.BillEntry
import com.labos.billing.internal.domain.DiscountEntry
import com.labos.billing.internal.domain.DiscountStatus
import com.labos.billing.internal.domain.MoneyEntry
import com.labos.billing.internal.domain.MoneyKind
import com.labos.billing.internal.domain.PaymentMethod
import com.labos.billing.internal.domain.RefundEntry
import com.labos.billing.internal.domain.RefundKind
import com.labos.billing.internal.domain.RefundStatus
import com.labos.billing.internal.domain.RegisterPatient
import com.labos.billing.internal.domain.RegisterPeriod
import com.labos.platform.IST
import com.labos.platform.Paise
import com.labos.platform.SiteId
import com.labos.platform.UserId
import com.labos.platform.atUtc
import org.jooq.Condition
import org.jooq.DSLContext
import org.jooq.Field
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import java.math.BigDecimal
import java.time.LocalDate
import java.time.OffsetDateTime

/** The accountant's registers, read from what the lab's bills, discounts and refunds hold (ADR-137). */
@Repository
internal class RegisterRepository(
    private val dsl: DSLContext,
) {
    /** The bills issued at [site] in [period], in number order; at most [limit]. */
    fun bills(
        site: SiteId,
        period: RegisterPeriod,
        limit: Int,
    ): List<BillEntry> {
        val cancelledAt =
            DSL.field(
                dsl
                    .select(REFUND.DECIDED_AT)
                    .from(REFUND)
                    .where(REFUND.BILL_ID.eq(BILL.ID), RefundRepository.CANCELS, REFUND.STATUS.eq(RefundStatus.ISSUED.code)),
            )
        val due = DSL.coalesce(BILL_DUE.DUE_PAISE, 0L)
        return dsl
            .select(
                BILL.ID,
                BILL.NUMBER,
                BILL.ISSUED_AT,
                BILL.PATIENT_NUMBER,
                BILL.PATIENT_NAME,
                BILL.RATE_CARD_NAME,
                BILL.CLIENT_GSTIN,
                BILL.SUBTOTAL_PAISE,
                BILL.DISCOUNT_PAISE,
                BILL.TOTAL_PAISE,
                due,
                cancelledAt,
            ).from(BILL)
            .leftJoin(BILL_DUE)
            .on(BILL_DUE.BILL_ID.eq(BILL.ID))
            .where(BILL.SITE_ID.eq(site.value), within(BILL.ISSUED_AT, period))
            .orderBy(BILL.ISSUED_AT, BILL.NUMBER)
            .limit(limit)
            .fetch {
                BillEntry(
                    billId = BillId(it[BILL.ID]),
                    number = it[BILL.NUMBER],
                    issuedAt = it[BILL.ISSUED_AT].toInstant(),
                    patient = RegisterPatient(it[BILL.PATIENT_NUMBER], it[BILL.PATIENT_NAME]),
                    rateCardName = it[BILL.RATE_CARD_NAME],
                    clientGstin = it[BILL.CLIENT_GSTIN],
                    subtotal = Paise(it[BILL.SUBTOTAL_PAISE]),
                    discount = Paise(it[BILL.DISCOUNT_PAISE] ?: 0L),
                    total = Paise(it[BILL.TOTAL_PAISE]),
                    due = Paise(it[due]),
                    cancelledAt = it[cancelledAt]?.toInstant(),
                )
            }
    }

    /** The discounts approved at [site] in [period], in the order they were; at most [limit]. */
    fun discounts(
        site: SiteId,
        period: RegisterPeriod,
        limit: Int,
    ): List<DiscountEntry> =
        dsl
            .select(
                DISCOUNT.VISIT_NUMBER,
                BILL.NUMBER,
                DISCOUNT.DECIDED_AT,
                DISCOUNT.SUBTOTAL_PAISE,
                DISCOUNT.PERCENT,
                DISCOUNT.AMOUNT_PAISE,
                DISCOUNT.REASON,
                DISCOUNT.REQUESTED_BY,
                DISCOUNT.DECIDED_BY,
            ).from(DISCOUNT)
            .leftJoin(BILL)
            .on(BILL.DISCOUNT_ID.eq(DISCOUNT.ID))
            .where(DISCOUNT.SITE_ID.eq(site.value), DISCOUNT.STATUS.eq(DiscountStatus.APPROVED.code))
            .and(within(DISCOUNT.DECIDED_AT, period))
            .orderBy(DISCOUNT.DECIDED_AT, DISCOUNT.ID)
            .limit(limit)
            .fetch {
                DiscountEntry(
                    visitNumber = it[DISCOUNT.VISIT_NUMBER],
                    billNumber = it[BILL.NUMBER],
                    approvedAt = checkNotNull(it[DISCOUNT.DECIDED_AT]).toInstant(),
                    subtotal = Paise(it[DISCOUNT.SUBTOTAL_PAISE]),
                    percent = it[DISCOUNT.PERCENT]?.toInt(),
                    amount = Paise(it[DISCOUNT.AMOUNT_PAISE]),
                    reason = it[DISCOUNT.REASON],
                    requestedBy = UserId(it[DISCOUNT.REQUESTED_BY]),
                    approvedBy = it[DISCOUNT.DECIDED_BY]?.let(::UserId),
                )
            }

    /** The refunds and cancellations issued at [site] in [period], in the order they were; at most [limit]. */
    fun refunds(
        site: SiteId,
        period: RegisterPeriod,
        limit: Int,
    ): List<RefundEntry> {
        val of = DSL.coalesce(BILL.NUMBER, ADVANCE.NUMBER)
        val patientNumber = DSL.coalesce(BILL.PATIENT_NUMBER, ADVANCE.PATIENT_NUMBER)
        val patientName = DSL.coalesce(BILL.PATIENT_NAME, ADVANCE.PATIENT_NAME)
        return dsl
            .select(
                REFUND.NUMBER,
                REFUND.DECIDED_AT,
                REFUND.BILL_ID,
                REFUND.ADVANCE_ID,
                of,
                patientNumber,
                patientName,
                REFUND.METHOD,
                REFUND.AMOUNT_PAISE,
                REFUND.KIND,
                REFUND.REASON,
                REFUND.REQUESTED_BY,
                REFUND.DECIDED_BY,
            ).from(REFUND)
            .leftJoin(BILL)
            .on(BILL.ID.eq(REFUND.BILL_ID))
            .leftJoin(ADVANCE)
            .on(ADVANCE.ID.eq(REFUND.ADVANCE_ID))
            .where(REFUND.SITE_ID.eq(site.value), REFUND.STATUS.eq(RefundStatus.ISSUED.code))
            .and(within(REFUND.DECIDED_AT, period))
            .orderBy(REFUND.DECIDED_AT, REFUND.ID)
            .limit(limit)
            .fetch {
                RefundEntry(
                    number = it[REFUND.NUMBER],
                    issuedAt = checkNotNull(it[REFUND.DECIDED_AT]).toInstant(),
                    billId = it[REFUND.BILL_ID]?.let(::BillId),
                    advanceId = it[REFUND.ADVANCE_ID]?.let(::AdvanceId),
                    of = it[of],
                    patient = RegisterPatient(it[patientNumber], it[patientName]),
                    method = it[REFUND.METHOD]?.let(PaymentMethod::fromCode),
                    amount = Paise(it[REFUND.AMOUNT_PAISE]),
                    kind = RefundKind.fromCode(it[REFUND.KIND]),
                    reason = it[REFUND.REASON],
                    requestedBy = UserId(it[REFUND.REQUESTED_BY]),
                    approvedBy = it[REFUND.DECIDED_BY]?.let(::UserId),
                )
            }
    }

    /**
     * The money [site] received and gave back in [period], in the order it moved; at most [limit]. Tax a
     * payer deducted and money moved between bills brought none, so they aren't in it (ADR-139).
     */
    fun money(
        site: SiteId,
        period: RegisterPeriod,
        limit: Int,
    ): List<MoneyEntry> {
        val at = DSL.field(DSL.name("moved_at"), OffsetDateTime::class.java)
        val payments =
            payments(MoneyKind.PAYMENT, PAYMENT.RECEIVED_AT, PAYMENT.AMOUNT_PAISE)
                .where(BILL.SITE_ID.eq(site.value), PAYMENT.METHOD.notIn(NO_MONEY), within(PAYMENT.RECEIVED_AT, period))
        val reversals =
            payments(MoneyKind.REVERSAL, PAYMENT.REVERSED_AT, PAYMENT.AMOUNT_PAISE.neg())
                .where(BILL.SITE_ID.eq(site.value), PAYMENT.METHOD.notIn(NO_MONEY), within(PAYMENT.REVERSED_AT, period))
        return payments
            .unionAll(reversals)
            .unionAll(advancesTaken(site, period))
            .unionAll(refundsGiven(site, period))
            .orderBy(at)
            .limit(limit)
            .fetch {
                MoneyEntry(
                    at = checkNotNull(it.value1()).toInstant(),
                    kind = MoneyKind.fromCode(it.value2()),
                    of = it.value3(),
                    patient = RegisterPatient(it.value4(), it.value5()),
                    method = PaymentMethod.fromCode(checkNotNull(it.value6())),
                    reference = it.value7(),
                    payer = it.value8(),
                    amount = it.value9(),
                    by = it.value10()?.let(::UserId),
                )
            }
    }

    /** The bills' payments as movements of [kind], each at [at] and of [amount]. */
    private fun payments(
        kind: MoneyKind,
        at: Field<OffsetDateTime>,
        amount: Field<Long>,
    ) = dsl
        .select(
            at.`as`("moved_at"),
            DSL.inline(kind.code),
            BILL.NUMBER,
            BILL.PATIENT_NUMBER,
            BILL.PATIENT_NAME,
            PAYMENT.METHOD,
            DSL.coalesce(PAYMENT.REFERENCE, PAYER_RECEIPT.REFERENCE),
            PAYER_RECEIPT.PAYER_NAME,
            amount,
            PAYMENT.RECEIVED_BY,
        ).from(PAYMENT)
        .join(BILL)
        .on(BILL.ID.eq(PAYMENT.BILL_ID))
        .leftJoin(PAYER_RECEIPT)
        .on(PAYER_RECEIPT.ID.eq(PAYMENT.PAYER_RECEIPT_ID))

    /** The advances [site] took in [period], as movements. */
    private fun advancesTaken(
        site: SiteId,
        period: RegisterPeriod,
    ) = dsl
        .select(
            ADVANCE.RECEIVED_AT.`as`("moved_at"),
            DSL.inline(MoneyKind.ADVANCE.code),
            ADVANCE.NUMBER,
            ADVANCE.PATIENT_NUMBER,
            ADVANCE.PATIENT_NAME,
            ADVANCE.METHOD,
            ADVANCE.REFERENCE,
            DSL.inline(null as String?),
            ADVANCE.AMOUNT_PAISE,
            ADVANCE.RECEIVED_BY,
        ).from(ADVANCE)
        .where(ADVANCE.SITE_ID.eq(site.value), ADVANCE.METHOD.notIn(NO_MONEY), within(ADVANCE.RECEIVED_AT, period))

    /** The money [site] gave back in [period], as movements. */
    private fun refundsGiven(
        site: SiteId,
        period: RegisterPeriod,
    ) = dsl
        .select(
            REFUND.DECIDED_AT.`as`("moved_at"),
            DSL.inline(MoneyKind.REFUND.code),
            DSL.coalesce(BILL.NUMBER, ADVANCE.NUMBER),
            DSL.coalesce(BILL.PATIENT_NUMBER, ADVANCE.PATIENT_NUMBER),
            DSL.coalesce(BILL.PATIENT_NAME, ADVANCE.PATIENT_NAME),
            REFUND.METHOD,
            DSL.inline(null as String?),
            DSL.inline(null as String?),
            REFUND.AMOUNT_PAISE.neg(),
            REFUND.COUNTS_FOR,
        ).from(REFUND)
        .leftJoin(BILL)
        .on(BILL.ID.eq(REFUND.BILL_ID))
        .leftJoin(ADVANCE)
        .on(ADVANCE.ID.eq(REFUND.ADVANCE_ID))
        .where(REFUND.SITE_ID.eq(site.value), REFUND.STATUS.eq(RefundStatus.ISSUED.code), REFUND.AMOUNT_PAISE.gt(0L))
        .and(RefundRepository.GIVES_MONEY)
        .and(within(REFUND.DECIDED_AT, period))

    /** What each payer owes at [sites] by how long ago its bills were issued, counted in days from [today] in IST. */
    fun ageing(
        sites: Collection<SiteId>,
        today: LocalDate,
    ): List<AgeingEntry> {
        /** The start of the day [days] ago: a bill issued since then is at most that old. */
        fun since(days: Long): OffsetDateTime = today.minusDays(days).atStartOfDay(IST).toInstant().atUtc()

        fun due(condition: Condition): Field<BigDecimal?> = DSL.sum(BILL_DUE.DUE_PAISE).filterWhere(condition)
        val issued = BILL_DUE.ISSUED_AT
        val upTo30 = due(issued.ge(since(FIRST)))
        val upTo60 = due(issued.lt(since(FIRST)).and(issued.ge(since(SECOND))))
        val upTo90 = due(issued.lt(since(SECOND)).and(issued.ge(since(THIRD))))
        val over90 = due(issued.lt(since(THIRD)))
        return dsl
            .select(BILL.RATE_CARD_NAME, DSL.count(), upTo30, upTo60, upTo90, over90)
            .from(BILL_DUE)
            .join(BILL)
            .on(BILL.ID.eq(BILL_DUE.BILL_ID))
            .where(BILL_DUE.DUE_PAISE.gt(0L), BILL_DUE.SITE_ID.`in`(sites.map { it.value }))
            .groupBy(BILL.RATE_CARD_NAME)
            .orderBy(BILL.RATE_CARD_NAME.asc().nullsFirst())
            .fetch {
                AgeingEntry(it.value1(), it.value2(), paise(it.value3()), paise(it.value4()), paise(it.value5()), paise(it.value6()))
            }
    }

    private fun within(
        at: Field<OffsetDateTime>,
        period: RegisterPeriod,
    ): Condition = at.ge(period.start.atUtc()).and(at.lt(period.end.atUtc()))

    private fun paise(sum: BigDecimal?): Paise = Paise(sum?.longValueExact() ?: 0L)

    private companion object {
        /** Where the ages of dues are parted, in days. */
        const val FIRST = 30L
        const val SECOND = 60L
        const val THIRD = 90L

        /** The ways a bill is settled, or an advance made, that bring no money. */
        val NO_MONEY = listOf(PaymentMethod.ADVANCE, PaymentMethod.TAX_DEDUCTED, PaymentMethod.MOVED).map { it.code }
    }
}

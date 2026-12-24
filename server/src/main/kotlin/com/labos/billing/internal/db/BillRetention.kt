package com.labos.billing.internal.db

import com.labos.billing.internal.db.jooq.Tables.BILL
import com.labos.billing.internal.db.jooq.Tables.BILL_DUE
import com.labos.billing.internal.db.jooq.Tables.BILL_LINE
import com.labos.billing.internal.db.jooq.Tables.BILL_MESSAGE
import com.labos.billing.internal.db.jooq.Tables.BILL_PACKAGE
import com.labos.billing.internal.db.jooq.Tables.DISCOUNT
import com.labos.billing.internal.db.jooq.Tables.PAYER_RECEIPT_LINE
import com.labos.billing.internal.db.jooq.Tables.PAYMENT
import com.labos.billing.internal.db.jooq.Tables.REFUND
import com.labos.billing.internal.db.jooq.Tables.UNMATCHED_PAYMENT
import com.labos.billing.internal.db.jooq.Tables.UPI_REQUEST
import com.labos.platform.IST
import com.labos.platform.RetainedRecord
import com.labos.platform.RetentionSource
import com.labos.platform.StoredFile
import com.labos.platform.atUtc
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import java.time.Instant
import java.time.Month
import java.util.UUID

/**
 * Bills past their period, with their payments and refunds (ADR-115). Books are kept by financial
 * year, so a bill's period starts when the year of its last entry ends.
 *
 * A bill stays while money is due on it or a payment for it is unmatched, and also when an advance
 * paid it, since what is left of an advance is counted from the payments made from it, or when a payer's
 * receipt covers it, since the receipt's money is the sum of its bills'.
 */
@Repository
internal class BillRetention(
    private val dsl: DSLContext,
) : RetentionSource {
    override val kind = "billing.bills"
    override val scheduleKey = "accounts"

    override fun pastPeriod(
        before: Instant,
        after: UUID?,
        limit: Int,
    ): List<RetainedRecord> {
        val at = financialYearStart(before).atUtc()
        return dsl
            .select(BILL.ID, BILL.PATIENT_ID)
            .from(BILL)
            .where(BILL.ISSUED_AT.lt(at))
            .and(after?.let(BILL.ID::gt) ?: DSL.noCondition())
            .andNotExists(dsl.selectOne().from(BILL_DUE).where(BILL_DUE.BILL_ID.eq(BILL.ID)).and(BILL_DUE.DUE_PAISE.gt(0L)))
            .andNotExists(
                dsl
                    .selectOne()
                    .from(PAYMENT)
                    .where(PAYMENT.BILL_ID.eq(BILL.ID))
                    .and(PAYMENT.RECEIVED_AT.ge(at).or(PAYMENT.ADVANCE_ID.isNotNull)),
            ).andNotExists(
                dsl
                    .selectOne()
                    .from(REFUND)
                    .where(REFUND.BILL_ID.eq(BILL.ID))
                    .and(REFUND.REQUESTED_AT.ge(at).or(REFUND.DECIDED_AT.ge(at))),
            ).andNotExists(
                dsl
                    .selectOne()
                    .from(UNMATCHED_PAYMENT)
                    .where(UNMATCHED_PAYMENT.BILL_ID.eq(BILL.ID))
                    .and(UNMATCHED_PAYMENT.REFUNDED_AT.isNull.or(UNMATCHED_PAYMENT.REFUNDED_AT.ge(at))),
            ).andNotExists(dsl.selectOne().from(PAYER_RECEIPT_LINE).where(PAYER_RECEIPT_LINE.BILL_ID.eq(BILL.ID)))
            .orderBy(BILL.ID)
            .limit(limit)
            .fetch { RetainedRecord(it.value1(), it.value2()) }
    }

    override fun delete(ids: Set<UUID>): List<StoredFile> {
        val discounts =
            dsl
                .select(BILL.DISCOUNT_ID)
                .from(BILL)
                .where(BILL.ID.`in`(ids))
                .and(BILL.DISCOUNT_ID.isNotNull)
                .fetchSet(BILL.DISCOUNT_ID)
        dsl.deleteFrom(UNMATCHED_PAYMENT).where(UNMATCHED_PAYMENT.BILL_ID.`in`(ids)).execute()
        dsl.deleteFrom(UPI_REQUEST).where(UPI_REQUEST.BILL_ID.`in`(ids)).execute()
        // A reversal names its payment, so it goes first.
        dsl.deleteFrom(REFUND).where(REFUND.BILL_ID.`in`(ids)).execute()
        dsl.deleteFrom(PAYMENT).where(PAYMENT.BILL_ID.`in`(ids)).execute()
        dsl.deleteFrom(BILL_MESSAGE).where(BILL_MESSAGE.BILL_ID.`in`(ids)).execute()
        dsl.deleteFrom(BILL_DUE).where(BILL_DUE.BILL_ID.`in`(ids)).execute()
        dsl.deleteFrom(BILL_LINE).where(BILL_LINE.BILL_ID.`in`(ids)).execute()
        dsl.deleteFrom(BILL_PACKAGE).where(BILL_PACKAGE.BILL_ID.`in`(ids)).execute()
        dsl.deleteFrom(BILL).where(BILL.ID.`in`(ids)).execute()
        dsl.deleteFrom(DISCOUNT).where(DISCOUNT.ID.`in`(discounts)).execute()
        return emptyList()
    }

    /** When the financial year [instant] falls in began: 1 April, Indian time. */
    private fun financialYearStart(instant: Instant): Instant {
        val day = instant.atZone(IST).toLocalDate()
        val april = day.withMonth(Month.APRIL.value).withDayOfMonth(1)
        return (if (day < april) april.minusYears(1) else april).atStartOfDay(IST).toInstant()
    }
}

package com.labos.billing.internal.db

import com.labos.billing.BillId
import com.labos.billing.internal.db.jooq.Tables.UNMATCHED_PAYMENT
import com.labos.billing.internal.db.jooq.tables.records.UnmatchedPaymentRecord
import com.labos.billing.internal.domain.GatewayRefund
import com.labos.billing.internal.domain.UnmatchedPayment
import com.labos.billing.internal.domain.UnmatchedReason
import com.labos.platform.Paise
import com.labos.platform.SiteId
import com.labos.platform.StaleVersion
import com.labos.platform.TenantContext
import com.labos.platform.UserId
import com.labos.platform.atUtc
import org.jooq.DSLContext
import org.springframework.stereotype.Repository
import java.util.UUID

/** The current lab's gateway payments that couldn't be applied to their bills (ADR-062). */
@Repository
internal class UnmatchedPaymentRepository(
    private val dsl: DSLContext,
) {
    fun insert(payment: UnmatchedPayment) {
        dsl
            .insertInto(UNMATCHED_PAYMENT)
            .set(UNMATCHED_PAYMENT.ID, payment.id)
            .set(UNMATCHED_PAYMENT.TENANT_ID, TenantContext.current().value)
            .set(UNMATCHED_PAYMENT.BILL_ID, payment.billId.value)
            .set(UNMATCHED_PAYMENT.SITE_ID, payment.siteId.value)
            .set(UNMATCHED_PAYMENT.AMOUNT_PAISE, payment.amount.value)
            .set(UNMATCHED_PAYMENT.UPI_REFERENCE, payment.upiReference)
            .set(UNMATCHED_PAYMENT.PAID_AT, payment.paidAt.atUtc())
            .set(UNMATCHED_PAYMENT.REASON, payment.reason.code)
            .set(UNMATCHED_PAYMENT.FOUND_AT, payment.foundAt.atUtc())
            .set(UNMATCHED_PAYMENT.VERSION, payment.version)
            .execute()
    }

    fun find(id: UUID): UnmatchedPayment? =
        dsl.selectFrom(UNMATCHED_PAYMENT).where(UNMATCHED_PAYMENT.ID.eq(id)).fetchOne()?.let(::toPayment)

    /** Those still to be given back, oldest first. */
    fun waiting(): List<UnmatchedPayment> =
        dsl
            .selectFrom(UNMATCHED_PAYMENT)
            .where(UNMATCHED_PAYMENT.REFUNDED_AT.isNull)
            .orderBy(UNMATCHED_PAYMENT.FOUND_AT, UNMATCHED_PAYMENT.ID)
            .fetch(::toPayment)

    /** Whether a refund with this reference of the gateway's is already recorded. */
    fun isRefundRecorded(reference: String): Boolean =
        dsl.fetchExists(UNMATCHED_PAYMENT, UNMATCHED_PAYMENT.REFUND_REFERENCE.eq(reference))

    /** Saves [payment]'s refund, unless another came first: then it is refused as stale. */
    fun refund(payment: UnmatchedPayment) {
        val refund = checkNotNull(payment.refund) { "Unmatched payment ${payment.id} has no refund to save" }
        val updated =
            dsl
                .update(UNMATCHED_PAYMENT)
                .set(UNMATCHED_PAYMENT.REFUND_REFERENCE, refund.reference)
                .set(UNMATCHED_PAYMENT.REFUNDED_AT, refund.recordedAt.atUtc())
                .set(UNMATCHED_PAYMENT.REFUNDED_BY, refund.recordedBy.value)
                .set(UNMATCHED_PAYMENT.VERSION, payment.version)
                .where(UNMATCHED_PAYMENT.ID.eq(payment.id))
                .and(UNMATCHED_PAYMENT.VERSION.eq(payment.version - 1))
                .execute()
        if (updated == 0) throw StaleVersion()
    }

    private fun toPayment(record: UnmatchedPaymentRecord): UnmatchedPayment =
        UnmatchedPayment(
            id = record.id,
            billId = BillId(record.billId),
            siteId = SiteId(record.siteId),
            amount = Paise(record.amountPaise),
            upiReference = record.upiReference,
            paidAt = record.paidAt.toInstant(),
            reason = UnmatchedReason.fromCode(record.reason),
            foundAt = record.foundAt.toInstant(),
            refund =
                record.refundReference?.let { reference ->
                    GatewayRefund(reference, checkNotNull(record.refundedAt).toInstant(), UserId(checkNotNull(record.refundedBy)))
                },
            version = record.version,
        )
}

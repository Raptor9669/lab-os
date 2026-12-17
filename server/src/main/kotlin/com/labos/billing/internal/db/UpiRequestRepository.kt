package com.labos.billing.internal.db

import com.labos.billing.BillId
import com.labos.billing.PaymentId
import com.labos.billing.internal.db.jooq.Tables.UPI_REQUEST
import com.labos.billing.internal.db.jooq.tables.records.UpiRequestRecord
import com.labos.billing.internal.domain.UpiRequest
import com.labos.billing.internal.domain.UpiRequestStatus
import com.labos.integration.Payee
import com.labos.integration.PaymentRequestId
import com.labos.platform.Paise
import com.labos.platform.SiteId
import com.labos.platform.TenantContext
import com.labos.platform.UserId
import com.labos.platform.atUtc
import org.jooq.DSLContext
import org.springframework.stereotype.Repository
import java.time.Instant
import java.util.UUID

/** The current lab's UPI QRs for bills (ADR-062). Row-level security limits every query to that lab. */
@Repository
internal class UpiRequestRepository(
    private val dsl: DSLContext,
) {
    fun insert(request: UpiRequest) {
        dsl
            .insertInto(UPI_REQUEST)
            .set(UPI_REQUEST.ID, request.id)
            .set(UPI_REQUEST.TENANT_ID, TenantContext.current().value)
            .set(UPI_REQUEST.BILL_ID, request.billId.value)
            .set(UPI_REQUEST.SITE_ID, request.siteId.value)
            .set(UPI_REQUEST.PAYMENT_REQUEST_ID, request.paymentRequestId.value)
            .set(UPI_REQUEST.AMOUNT_PAISE, request.amount.value)
            .set(UPI_REQUEST.UPI_URI, request.upiUri)
            .set(UPI_REQUEST.PAYEE_VPA, request.payee.vpa)
            .set(UPI_REQUEST.PAYEE_NAME, request.payee.name)
            .set(UPI_REQUEST.REQUESTED_AT, request.requestedAt.atUtc())
            .set(UPI_REQUEST.REQUESTED_BY, request.requestedBy.value)
            .set(UPI_REQUEST.EXPIRES_AT, request.expiresAt.atUtc())
            .set(UPI_REQUEST.STATUS, request.status.code)
            .execute()
    }

    /** QR [id], locked until the transaction ends when [lock]. */
    fun find(
        id: UUID,
        lock: Boolean = false,
    ): UpiRequest? =
        dsl
            .selectFrom(UPI_REQUEST)
            .where(UPI_REQUEST.ID.eq(id))
            .let { if (lock) it.forUpdate() else it }
            .fetchOne(::toRequest)

    /** [bill]'s QR still stored as waiting, expired or not. */
    fun waiting(bill: BillId): UpiRequest? =
        dsl
            .selectFrom(UPI_REQUEST)
            .where(UPI_REQUEST.BILL_ID.eq(bill.value))
            .and(UPI_REQUEST.STATUS.eq(UpiRequestStatus.WAITING.code))
            .fetchOne(::toRequest)

    /** The QR waiting and not yet expired at [now] for each of [bills] that has one. */
    fun payableAt(
        bills: Collection<BillId>,
        now: Instant,
    ): Map<BillId, UpiRequest> =
        dsl
            .selectFrom(UPI_REQUEST)
            .where(UPI_REQUEST.BILL_ID.`in`(bills.map { it.value }))
            .and(UPI_REQUEST.STATUS.eq(UpiRequestStatus.WAITING.code))
            .and(UPI_REQUEST.EXPIRES_AT.gt(now.atUtc()))
            .fetch(::toRequest)
            .associateBy { it.billId }

    /** Settles QR [id] as [status], which the caller holds locked: a cancelled QR is still paid when the gateway took the money. */
    fun settle(
        id: UUID,
        status: UpiRequestStatus,
        at: Instant,
        payment: PaymentId? = null,
        cancelledBy: UserId? = null,
    ) {
        dsl
            .update(UPI_REQUEST)
            .set(UPI_REQUEST.STATUS, status.code)
            .set(UPI_REQUEST.SETTLED_AT, at.atUtc())
            .set(UPI_REQUEST.PAYMENT_ID, payment?.value)
            .set(UPI_REQUEST.CANCELLED_BY, cancelledBy?.value)
            .where(UPI_REQUEST.ID.eq(id))
            .execute()
    }

    private fun toRequest(record: UpiRequestRecord): UpiRequest =
        UpiRequest(
            id = record.id,
            billId = BillId(record.billId),
            siteId = SiteId(record.siteId),
            paymentRequestId = PaymentRequestId(record.paymentRequestId),
            amount = Paise(record.amountPaise),
            upiUri = record.upiUri,
            payee = Payee(record.payeeVpa, record.payeeName),
            requestedAt = record.requestedAt.toInstant(),
            requestedBy = UserId(record.requestedBy),
            expiresAt = record.expiresAt.toInstant(),
            status = UpiRequestStatus.fromCode(record.status),
            paymentId = record.paymentId?.let(::PaymentId),
        )
}

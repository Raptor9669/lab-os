package com.labos.billing.internal.app

import com.labos.billing.BillId
import com.labos.billing.PaymentId
import com.labos.billing.internal.BillingFeatures
import com.labos.billing.internal.BillingPermissions
import com.labos.billing.internal.db.BillRepository
import com.labos.billing.internal.db.DueRepository
import com.labos.billing.internal.db.PayerReceiptRepository
import com.labos.billing.internal.db.PaymentRepository
import com.labos.billing.internal.db.RefundRepository
import com.labos.billing.internal.db.UnmatchedPaymentRepository
import com.labos.billing.internal.db.UpiRequestRepository
import com.labos.billing.internal.domain.Bill
import com.labos.billing.internal.domain.BillCancelled
import com.labos.billing.internal.domain.ChequeWaiting
import com.labos.billing.internal.domain.InvalidUpiRequest
import com.labos.billing.internal.domain.Payment
import com.labos.billing.internal.domain.PaymentMethod
import com.labos.billing.internal.domain.RefundPending
import com.labos.billing.internal.domain.UnmatchedPayment
import com.labos.billing.internal.domain.UnmatchedReason
import com.labos.billing.internal.domain.UpiRequest
import com.labos.billing.internal.domain.UpiRequestClosed
import com.labos.billing.internal.domain.UpiRequestState
import com.labos.billing.internal.domain.UpiRequestStatus
import com.labos.integration.Payments
import com.labos.integration.UpiOrder
import com.labos.integration.events.PaymentConfirmed
import com.labos.platform.ActorContext
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.Entitlements
import com.labos.platform.FieldError
import com.labos.platform.Ids
import com.labos.platform.Paise
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import com.labos.platform.TenantEventListener
import com.labos.platform.UserId
import com.labos.platform.nowMicros
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Instant
import java.util.UUID

/**
 * A bill's UPI QR for the exact amount, through the lab's own gateway (REQ-BILL-015, ADR-062). A
 * bill has at most one waiting: making another cancels it, and while it waits the bill takes no
 * other payment or refund, so money can't arrive twice for one due. The gateway's confirmation
 * records the payment, received by whoever made the QR, unless it can no longer be applied.
 */
@Service
internal class UpiRequests(
    private val entitlements: Entitlements,
    private val policy: Policy,
    private val bills: BillRepository,
    private val paymentRecords: PaymentRepository,
    private val refunds: RefundRepository,
    private val dues: DueRepository,
    private val upis: UpiRequestRepository,
    private val receipts: PayerReceiptRepository,
    private val unmatched: UnmatchedPaymentRepository,
    private val money: DeskMoney,
    private val payments: Payments,
    private val recorder: PaymentRecorder,
    private val auditLog: AuditLog,
    private val clock: Clock,
) {
    /** A QR for [amount] of [billId]'s due, cancelling the one waiting for it, if any. */
    @Transactional
    fun make(
        billId: BillId,
        amount: Paise,
    ): UpiRequest {
        val bill = allowed(billId)
        money.lockPayer(bill.patientId)
        checkOpen(bill.id)
        val due = dues.on(bill.id)
        when {
            amount <= Paise.ZERO -> throw InvalidUpiRequest(listOf(FieldError(AMOUNT, "Size")))
            amount > due -> throw InvalidUpiRequest(listOf(FieldError(AMOUNT, "MoreThanDue")))
        }
        val me = currentUser()
        val now = clock.nowMicros()
        upis.waiting(bill.id)?.let { cancelled(bill, it, me, now) }
        val id = Ids.new()
        val asked = payments.requestUpi(UpiOrder(UpiRequest.referenceOf(id), amount, "Bill ${bill.number}"))
        val request =
            UpiRequest(
                id = id,
                billId = bill.id,
                siteId = bill.siteId,
                paymentRequestId = asked.id,
                amount = amount,
                upiUri = asked.upiUri,
                payee = asked.payee,
                requestedAt = now,
                requestedBy = me,
                expiresAt = asked.expiresAt,
                status = UpiRequestStatus.WAITING,
            )
        upis.insert(request)
        record("billing.upi-request.made", bill, request)
        return request
    }

    /** Refuses a QR for a cancelled [bill], or for one that a refund or a cheque waits for. */
    private fun checkOpen(bill: BillId) {
        if (refunds.cancelled(listOf(bill)).isNotEmpty()) throw BillCancelled()
        if (refunds.isWaiting(bill, null)) throw RefundPending()
        if (receipts.waitingFor(listOf(bill)).isNotEmpty()) throw ChequeWaiting()
    }

    @Transactional(readOnly = true)
    fun find(
        billId: BillId,
        id: UUID,
    ): UpiRequest {
        val bill = allowed(billId)
        return upis.find(id)?.takeIf { it.billId == bill.id } ?: throw ResourceNotFound("billing.upi-request")
    }

    /** Cancels waiting QR [id] of [billId] at the gateway, so the bill can be paid otherwise. */
    @Transactional
    fun cancel(
        billId: BillId,
        id: UUID,
    ): UpiRequest {
        val bill = allowed(billId)
        val request = upis.find(id, lock = true)?.takeIf { it.billId == bill.id } ?: throw ResourceNotFound("billing.upi-request")
        if (request.stateAt(clock.nowMicros()) != UpiRequestState.WAITING) throw UpiRequestClosed()
        val me = currentUser()
        cancelled(bill, request, me, clock.nowMicros())
        return request.copy(status = UpiRequestStatus.CANCELLED)
    }

    /**
     * Records the payment the gateway confirmed for one of the lab's QRs, once: on the bill, by
     * the gateway's UPI method, when it can still be applied there; otherwise the QR is unmatched,
     * and the money waits among the [UnmatchedPayments] for someone to give it back at the gateway. Runs as the system, on the event.
     */
    @Transactional
    fun confirmed(event: PaymentConfirmed) {
        val id = UpiRequest.idOf(event.reference) ?: return
        val named = upis.find(id)
        if (named == null) {
            log.warn("The gateway confirmed payment request {}, which names no UPI QR", event.paymentRequestId)
            return
        }
        val bill = checkNotNull(bills.find(named.billId)) { "UPI QR ${named.id}'s bill is gone" }
        // The payer first, then the QR, as making a QR takes them: the other order could deadlock with it.
        money.lockPayer(bill.patientId)
        val request = checkNotNull(upis.find(id, lock = true)) { "A UPI QR is never deleted" }
        if (request.status == UpiRequestStatus.PAID || request.status == UpiRequestStatus.UNMATCHED) return
        val now = clock.nowMicros()
        // The desk may have recorded this very payment by its UTR while the gateway was slow: the money is on the bill once.
        val byHand =
            paymentRecords.ofBills(listOf(bill.id))[bill.id].orEmpty().firstOrNull {
                it.reversedAt == null && it.reference == event.upiReference && it.amount == event.amount
            }
        if (byHand != null) {
            upis.settle(request.id, UpiRequestStatus.PAID, now, byHand.id)
            record("billing.upi-request.recorded-by-hand", bill, request, mapOf("payment" to byHand.id.value))
            return
        }
        val problem = whyUnmatched(bill, event)
        if (problem == null) putOnBill(bill, request, event, now) else setAside(bill, request, event, problem, now)
    }

    /** Why [bill] can't take the money of [event]; null when it can. */
    private fun whyUnmatched(
        bill: Bill,
        event: PaymentConfirmed,
    ): UnmatchedReason? =
        when {
            refunds.cancelled(listOf(bill.id)).isNotEmpty() -> UnmatchedReason.BILL_CANCELLED
            refunds.isCancellationWaiting(bill.id) -> UnmatchedReason.CANCELLATION_WAITING
            receipts.waitingFor(listOf(bill.id)).isNotEmpty() -> UnmatchedReason.CHEQUE_WAITING
            money.isRecorded(event.upiReference) -> UnmatchedReason.REFERENCE_USED
            event.amount > dues.on(bill.id) -> UnmatchedReason.MORE_THAN_DUE
            else -> null
        }

    private fun setAside(
        bill: Bill,
        request: UpiRequest,
        event: PaymentConfirmed,
        reason: UnmatchedReason,
        at: Instant,
    ) {
        upis.settle(request.id, UpiRequestStatus.UNMATCHED, at)
        unmatched.insert(UnmatchedPayment(request.id, bill.id, bill.siteId, event.amount, event.upiReference, event.paidAt, reason, at))
        log.warn("The gateway's payment for UPI QR {} can't be applied to its bill: {}", request.id, reason.code)
        record("billing.upi-request.unmatched", bill, request, mapOf("reason" to reason.code))
    }

    private fun putOnBill(
        bill: Bill,
        request: UpiRequest,
        event: PaymentConfirmed,
        at: Instant,
    ) {
        val due = dues.on(bill.id)
        val payment =
            Payment(
                id = PaymentId(Ids.new()),
                billId = bill.id,
                patientId = bill.patientId,
                method = PaymentMethod.UPI_GATEWAY,
                amount = event.amount,
                reference = event.upiReference,
                receivedAt = event.paidAt,
                receivedBy = request.requestedBy,
            )
        paymentRecords.insert(payment)
        dues.settle(bill.id, payment.amount)
        upis.settle(request.id, UpiRequestStatus.PAID, at, payment.id)
        recorder.recorded(bill, payment, due - payment.amount)
    }

    private fun allowed(billId: BillId): Bill {
        entitlements.require(BillingFeatures.BILLS)
        policy.require(BillingPermissions.TAKE_PAYMENTS, Purpose.BILLING)
        return bills.find(billId)?.takeIf { policy.allows(BillingPermissions.TAKE_PAYMENTS, it.siteId) }
            ?: throw ResourceNotFound("bill")
    }

    private fun cancelled(
        bill: Bill,
        request: UpiRequest,
        by: UserId,
        at: Instant,
    ) {
        payments.cancel(request.paymentRequestId)
        upis.settle(request.id, UpiRequestStatus.CANCELLED, at, cancelledBy = by)
        record("billing.upi-request.cancelled", bill, request)
    }

    private fun record(
        action: String,
        bill: Bill,
        request: UpiRequest,
        detail: Map<String, Any> = emptyMap(),
    ) {
        auditLog.record(
            AuditEntry(
                action,
                "billing.upi-request",
                request.id,
                Purpose.BILLING,
                detail = mapOf("bill" to bill.id.value, "number" to bill.number, "amountPaise" to request.amount.value) + detail,
            ),
        )
    }

    private fun currentUser(): UserId = checkNotNull(ActorContext.current().userId) { "A staff member makes a UPI QR" }

    private companion object {
        val log = LoggerFactory.getLogger(UpiRequests::class.java)
        const val AMOUNT = "amountPaise"
    }
}

/** Hears the gateway's confirmations of the QRs' payments. */
@Component
internal class GatewayPaymentListener(
    private val upis: UpiRequests,
) {
    @TenantEventListener
    fun on(event: PaymentConfirmed) = upis.confirmed(event)
}

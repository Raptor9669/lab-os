package com.labos.billing.internal.app

import com.labos.billing.BillId
import com.labos.billing.PaymentId
import com.labos.billing.internal.BillingFeatures
import com.labos.billing.internal.BillingPermissions
import com.labos.billing.internal.db.AdvanceRepository
import com.labos.billing.internal.db.BillRepository
import com.labos.billing.internal.db.DueRepository
import com.labos.billing.internal.db.PayerReceiptRepository
import com.labos.billing.internal.db.PaymentRepository
import com.labos.billing.internal.db.RefundRepository
import com.labos.billing.internal.db.UpiRequestRepository
import com.labos.billing.internal.domain.Bill
import com.labos.billing.internal.domain.BillCancelled
import com.labos.billing.internal.domain.ChequeWaiting
import com.labos.billing.internal.domain.InvalidPayment
import com.labos.billing.internal.domain.Payment
import com.labos.billing.internal.domain.PaymentForm
import com.labos.billing.internal.domain.PaymentMethod
import com.labos.billing.internal.domain.RefundPending
import com.labos.billing.internal.domain.UpiPaymentWaiting
import com.labos.identity.PatientRecords
import com.labos.platform.ActorContext
import com.labos.platform.Entitlements
import com.labos.platform.FieldError
import com.labos.platform.Ids
import com.labos.platform.Paise
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import com.labos.platform.nowMicros
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/**
 * Takes a payment against a bill (REQ-BILL-003, REQ-BILL-004, REQ-BILL-010, ADR-040, ADR-054): cash
 * at the desk, UPI to the lab's own QR, a card on the lab's machine or a bank transfer with its
 * reference (ADR-120), or part of one of the patient's advances; never more than is due, and cash within the legal limit.
 */
@Service
internal class TakePayment(
    private val entitlements: Entitlements,
    private val policy: Policy,
    private val bills: BillRepository,
    private val paymentRecords: PaymentRepository,
    private val advances: AdvanceRepository,
    private val dues: DueRepository,
    private val refunds: RefundRepository,
    private val money: DeskMoney,
    private val upis: UpiRequestRepository,
    private val receipts: PayerReceiptRepository,
    private val recorder: PaymentRecorder,
    private val clock: Clock,
) {
    @Transactional
    fun take(
        billId: BillId,
        form: PaymentForm,
    ): Bill {
        entitlements.require(BillingFeatures.BILLS)
        policy.require(BillingPermissions.TAKE_PAYMENTS, Purpose.BILLING)
        val bill =
            bills.find(billId)?.takeIf { policy.allows(BillingPermissions.TAKE_PAYMENTS, it.siteId) } ?: throw ResourceNotFound("bill")
        // What is due, what is left of an advance, and the cash taken, are read under the patient's
        // lock, so they stay true until this payment is recorded.
        val payer = money.lockPayer(bill.patientId)
        checkOpen(bill.id)
        val due = dues.on(bill.id)
        val reference = checked(bill, form, due, payer)
        val now = clock.nowMicros()
        money.checkDayOpen(bill.siteId, ActorContext.current().userId, now)
        if (form.method == PaymentMethod.CASH) money.checkCashLimit(payer, paymentRecords.cashFor(bill.id), form.amount, now)
        val payment =
            Payment(
                id = PaymentId(Ids.new()),
                billId = bill.id,
                patientId = bill.patientId,
                method = form.method,
                amount = form.amount,
                reference = reference,
                receivedAt = now,
                receivedBy = ActorContext.current().userId,
                advanceId = form.advanceId,
            )
        paymentRecords.insert(payment)
        dues.settle(bill.id, payment.amount)
        recorder.recorded(bill, payment, due - payment.amount)
        return bill
    }

    /** Refuses a payment for a cancelled [bill], or for one that a cancellation, a UPI QR or a cheque waits for. */
    private fun checkOpen(bill: BillId) {
        if (refunds.cancelled(listOf(bill)).isNotEmpty()) throw BillCancelled()
        if (refunds.isCancellationWaiting(bill)) throw RefundPending()
        if (upis.payableAt(listOf(bill), clock.nowMicros()).isNotEmpty()) throw UpiPaymentWaiting()
        if (receipts.waitingFor(listOf(bill)).isNotEmpty()) throw ChequeWaiting()
    }

    /** The reference [form] carries, in capitals, or every reason it can't be taken. */
    private fun checked(
        bill: Bill,
        form: PaymentForm,
        due: Paise,
        payer: PatientRecords,
    ): String? {
        val errors = mutableListOf<FieldError>()
        if (form.amount <= Paise.ZERO) {
            errors += FieldError(AMOUNT, "Size")
        } else if (form.amount > due) {
            errors += FieldError(AMOUNT, "MoreThanDue")
        }
        val (reference, problem) = money.reference(form.method, form.reference)
        if (problem != null) errors += FieldError(REFERENCE, problem)
        advanceProblem(form, payer)?.let(errors::add)
        if (errors.isNotEmpty()) throw InvalidPayment(errors)
        return reference
    }

    /** Why [form]'s advance can't pay the bill: missing, not asked for, not the [payer]'s on any of their records, or too little left. */
    private fun advanceProblem(
        form: PaymentForm,
        payer: PatientRecords,
    ): FieldError? {
        if (form.method != PaymentMethod.ADVANCE) return form.advanceId?.let { FieldError(ADVANCE, "NotAllowed") }
        val advance =
            form.advanceId?.let(advances::find) ?: return FieldError(ADVANCE, if (form.advanceId == null) "Required" else "Unknown")
        if (advance.patientId !in payer.all) return FieldError(ADVANCE, "Unknown")
        val spent = advances.spent(listOf(advance.id))[advance.id] ?: Paise.ZERO
        val left = advance.amount - spent - (refunds.reserved(listOf(advance.id))[advance.id] ?: Paise.ZERO)
        return if (form.amount > left) FieldError(AMOUNT, "MoreThanLeft") else null
    }

    private companion object {
        /** The request's fields. */
        const val AMOUNT = "amountPaise"
        const val REFERENCE = "reference"
        const val ADVANCE = "advanceId"
    }
}

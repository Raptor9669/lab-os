package com.labos.billing.internal.app

import com.labos.billing.BillId
import com.labos.billing.PaymentId
import com.labos.billing.events.PaymentReceived
import com.labos.billing.internal.BillingFeatures
import com.labos.billing.internal.BillingPermissions
import com.labos.billing.internal.db.BillRepository
import com.labos.billing.internal.domain.Bill
import com.labos.billing.internal.domain.CashLimitReached
import com.labos.billing.internal.domain.InvalidPayment
import com.labos.billing.internal.domain.Payment
import com.labos.billing.internal.domain.PaymentForm
import com.labos.billing.internal.domain.PaymentMethod
import com.labos.platform.ActorContext
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.Entitlements
import com.labos.platform.FieldError
import com.labos.platform.IST
import com.labos.platform.Ids
import com.labos.platform.Paise
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import com.labos.platform.TenantContext
import com.labos.platform.nowMicros
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Instant
import java.util.Locale

/**
 * Takes a payment against a bill (REQ-BILL-003, REQ-BILL-004, ADR-040): cash at the desk, or UPI
 * to the lab's own QR with its reference; never more than is due, and cash within the legal limit.
 */
@Service
internal class TakePayment(
    private val entitlements: Entitlements,
    private val policy: Policy,
    private val bills: BillRepository,
    private val properties: BillingProperties,
    private val auditLog: AuditLog,
    private val events: ApplicationEventPublisher,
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
        // What is due, and the cash taken, are read under the patient's lock, so they stay true
        // until this payment is recorded.
        bills.lockPayer(bill.patientId)
        val due = bill.total - bills.paid(bill.id)
        val reference = checked(form, due)
        val now = clock.nowMicros()
        if (form.method == PaymentMethod.CASH) checkCashLimit(bill, form.amount, now)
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
            )
        bills.insert(payment)
        recorded(bill, payment, due - payment.amount)
        return bill
    }

    /** The UPI reference [form] carries, in capitals, or every reason it can't be taken. */
    private fun checked(
        form: PaymentForm,
        due: Paise,
    ): String? {
        val errors = mutableListOf<FieldError>()
        if (form.amount <= Paise.ZERO) {
            errors += FieldError(AMOUNT, "Size")
        } else if (form.amount > due) {
            errors += FieldError(AMOUNT, "MoreThanDue")
        }
        val reference = form.reference?.trim()?.uppercase(Locale.ROOT)?.takeIf { it.isNotEmpty() }
        val problem =
            when {
                form.method == PaymentMethod.CASH -> if (reference == null) null else "NotAllowed"
                reference == null -> "Required"
                !UPI_REFERENCE.matches(reference) -> "Format"
                bills.isRecorded(reference) -> "Used"
                else -> null
            }
        if (problem != null) errors += FieldError(REFERENCE, problem)
        if (errors.isNotEmpty()) throw InvalidPayment(errors)
        return reference
    }

    /**
     * Refuses cash that would bring the cash for [bill], or from its patient on the day in IST, to
     * the limit (plan §4.5): one transaction and one event are the bill, the person the patient.
     */
    private fun checkCashLimit(
        bill: Bill,
        amount: Paise,
        now: Instant,
    ) {
        val day = now.atZone(IST).toLocalDate()
        val fromPatient = bills.cashFrom(bill.patientId, day.atStartOfDay(IST).toInstant(), day.plusDays(1).atStartOfDay(IST).toInstant())
        val limit = properties.cashLimit
        if (bills.cashFor(bill.id) + amount >= limit || fromPatient + amount >= limit) throw CashLimitReached()
    }

    private fun recorded(
        bill: Bill,
        payment: Payment,
        due: Paise,
    ) {
        auditLog.record(
            AuditEntry(
                "billing.payment.received",
                "billing.payment",
                payment.id.value,
                Purpose.BILLING,
                detail =
                    mapOf(
                        "bill" to bill.id.value,
                        "number" to bill.number,
                        "method" to payment.method,
                        "amountPaise" to payment.amount.value,
                    ),
            ),
        )
        events.publishEvent(
            PaymentReceived(
                eventId = Ids.new(),
                tenantId = TenantContext.current(),
                occurredAt = payment.receivedAt,
                paymentId = payment.id,
                billId = bill.id,
                visitId = bill.visitId,
                amount = payment.amount,
                due = due,
            ),
        )
    }

    private companion object {
        /** The request's fields. */
        const val AMOUNT = "amountPaise"
        const val REFERENCE = "reference"

        /** What UPI apps show as the payment's reference, as the desk copies it (ADR-040). */
        val UPI_REFERENCE = Regex("^[A-Z0-9]{6,35}$")
    }
}

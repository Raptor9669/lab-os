package com.labos.billing.internal.app

import com.labos.billing.PaymentId
import com.labos.billing.RefundId
import com.labos.billing.events.BillCancelled
import com.labos.billing.events.BillCredited
import com.labos.billing.events.RefundIssued
import com.labos.billing.internal.BillingFeatures
import com.labos.billing.internal.BillingPermissions
import com.labos.billing.internal.db.AdvanceRepository
import com.labos.billing.internal.db.BillRepository
import com.labos.billing.internal.db.DiscountRepository
import com.labos.billing.internal.db.DueRepository
import com.labos.billing.internal.db.PayerReceiptRepository
import com.labos.billing.internal.db.PaymentRepository
import com.labos.billing.internal.db.RefundRepository
import com.labos.billing.internal.db.UpiRequestRepository
import com.labos.billing.internal.domain.Advance
import com.labos.billing.internal.domain.Bill
import com.labos.billing.internal.domain.BillDue
import com.labos.billing.internal.domain.ChequeWaiting
import com.labos.billing.internal.domain.DiscountStatus
import com.labos.billing.internal.domain.FinancialYear
import com.labos.billing.internal.domain.InvalidRefund
import com.labos.billing.internal.domain.OwnRefund
import com.labos.billing.internal.domain.PaidByPayer
import com.labos.billing.internal.domain.Payment
import com.labos.billing.internal.domain.PaymentMethod
import com.labos.billing.internal.domain.Refund
import com.labos.billing.internal.domain.RefundDecided
import com.labos.billing.internal.domain.RefundForm
import com.labos.billing.internal.domain.RefundKind
import com.labos.billing.internal.domain.RefundPending
import com.labos.billing.internal.domain.RefundStatus
import com.labos.billing.internal.domain.RefundTerms
import com.labos.billing.internal.domain.SeriesFull
import com.labos.billing.internal.domain.UpiPaymentWaiting
import com.labos.orders.OrderItems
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
import com.labos.platform.SiteId
import com.labos.platform.Sites
import com.labos.platform.StaleVersion
import com.labos.platform.TenantContext
import com.labos.platform.UserId
import com.labos.platform.nowMicros
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Instant
import com.labos.billing.internal.domain.BillCancelled as BillIsCancelled

/**
 * Refunds (REQ-BILL-012, ADR-055): money given back for a bill or an advance, with a reason, asked for
 * by a biller and issued by someone who approves refunds at its site, at once when they asked for it
 * themselves. A refund that cancels its bill gives back everything paid on it. The same workflow puts a
 * bill right (ADR-139): cancelled to be billed again, a payment reversed, or a credit. Its bill, or its
 * advance, and the patient's payments are locked while it is checked, in the order bills take them:
 * the site, then the patient.
 */
@Service
internal class Refunds(
    private val entitlements: Entitlements,
    private val policy: Policy,
    private val sites: Sites,
    private val prefixes: SitePrefixes,
    private val bills: BillRepository,
    private val paymentRecords: PaymentRepository,
    private val advances: AdvanceRepository,
    private val refunds: RefundRepository,
    private val dues: DueRepository,
    private val money: DeskMoney,
    private val upis: UpiRequestRepository,
    private val receipts: PayerReceiptRepository,
    private val discounts: DiscountRepository,
    private val moves: AdvanceMoves,
    private val orderItems: OrderItems,
    private val auditLog: AuditLog,
    private val events: ApplicationEventPublisher,
    private val clock: Clock,
) {
    /** Asks for [form]: issued at once when the staff member approves refunds at its site, else waiting. */
    @Transactional
    fun request(form: RefundForm): Refund {
        allowed(BillingPermissions.REQUEST_REFUNDS)
        val reason = form.reason.trim()
        RefundTerms.errors(form, reason).takeIf { it.isNotEmpty() }?.let { throw InvalidRefund(it) }
        val subject = subject(form)
        lock(subject)
        if (refunds.isWaiting(subject.bill?.id, subject.advance?.id)) throw RefundPending()
        if (subject.bill != null && upis.payableAt(listOf(subject.bill.id), clock.nowMicros()).isNotEmpty()) throw UpiPaymentWaiting()
        if (subject.bill != null && receipts.waitingFor(listOf(subject.bill.id)).isNotEmpty()) throw ChequeWaiting()
        val settled = settled(subject, form)
        val me = currentUser()
        val now = clock.nowMicros()
        val asked =
            Refund(
                id = RefundId(Ids.new()),
                siteId = subject.siteId,
                patientId = subject.patientId,
                billId = subject.bill?.id,
                advanceId = subject.advance?.id,
                kind = form.kind,
                method = settled.method,
                amount = settled.amount,
                reason = reason,
                status = RefundStatus.PENDING,
                requestedAt = now,
                requestedBy = me,
                paymentId = form.paymentId,
                // A payment typed wrong is out of the till it was put in, whoever noticed.
                countsFor = settled.takenBy ?: me,
            )
        refunds.insert(asked)
        record("billing.refund.requested", asked)
        return if (policy.allows(BillingPermissions.APPROVE_REFUNDS, subject.siteId)) issue(asked, subject, me, now) else asked
    }

    /**
     * Issues waiting refund [id] at [version], when someone else asked for it. The money counts in the
     * requester's day, who hands it back, unless the approver does: [handedBackByMe] (ADR-139).
     */
    @Transactional
    fun approve(
        id: RefundId,
        version: Int,
        handedBackByMe: Boolean = false,
    ): Refund {
        allowed(BillingPermissions.APPROVE_REFUNDS)
        val refund = waiting(id, version)
        val me = currentUser()
        if (refund.requestedBy == me) throw OwnRefund()
        val subject = subjectOf(refund)
        lock(subject)
        val counted = if (handedBackByMe && refund.kind.givesMoney) refund.copy(countsFor = me) else refund
        return issue(counted, subject, me, clock.nowMicros())
    }

    /** Refuses waiting refund [id] at [version], with [note] saying why. */
    @Transactional
    fun refuse(
        id: RefundId,
        version: Int,
        note: String,
    ): Refund {
        allowed(BillingPermissions.APPROVE_REFUNDS)
        val trimmed = note.trim()
        RefundTerms.text("note", trimmed)?.let { throw InvalidRefund(listOf(it)) }
        val refund = waiting(id, version)
        return decide(refund.decided(RefundStatus.REFUSED, currentUser(), clock.nowMicros(), trimmed), "billing.refund.refused")
    }

    /** Withdraws waiting refund [id] at [version]. */
    @Transactional
    fun withdraw(
        id: RefundId,
        version: Int,
    ): Refund {
        allowed(BillingPermissions.REQUEST_REFUNDS)
        val refund = waiting(id, version, BillingPermissions.REQUEST_REFUNDS)
        return decide(refund.decided(RefundStatus.WITHDRAWN, currentUser(), clock.nowMicros()), "billing.refund.withdrawn")
    }

    /** What a refund is for: a bill or an advance, at its site, for its patient. */
    private data class Subject(
        val bill: Bill?,
        val advance: Advance?,
    ) {
        val siteId get() = bill?.siteId ?: checkNotNull(advance).siteId
        val patientId get() = bill?.patientId ?: checkNotNull(advance).patientId
    }

    /** [form]'s bill or advance, at a site the staff member asks for refunds at: elsewhere it is none to them. */
    private fun subject(form: RefundForm): Subject {
        val visible = { site: SiteId -> policy.allows(BillingPermissions.REQUEST_REFUNDS, site) }
        return form.billId?.let { id -> Subject(bills.find(id)?.takeIf { visible(it.siteId) } ?: throw ResourceNotFound("bill"), null) }
            ?: Subject(null, form.advanceId?.let(advances::find)?.takeIf { visible(it.siteId) } ?: throw ResourceNotFound("advance"))
    }

    private fun subjectOf(refund: Refund): Subject =
        Subject(refund.billId?.let { checkNotNull(bills.find(it)) }, refund.advanceId?.let { checkNotNull(advances.find(it)) })

    /** Locks what the refund reads and numbers: the site's series and prefix, then the patient's payments. */
    private fun lock(subject: Subject) {
        bills.lockSite(subject.siteId)
        money.lockPayer(subject.patientId)
    }

    /** What a refund moves: how much, how, and for a reversal who took the payment. */
    private data class Settled(
        val amount: Paise,
        val method: PaymentMethod? = null,
        val takenBy: UserId? = null,
    )

    /** What [form] of [subject] moves now, or every reason it can't be asked for. */
    private fun settled(
        subject: Subject,
        form: RefundForm,
        except: Refund? = null,
    ): Settled {
        if (subject.bill != null && refunds.cancelled(listOf(subject.bill.id)).isNotEmpty()) throw BillIsCancelled()
        return when (form.kind) {
            RefundKind.REFUND -> {
                val amount = checkNotNull(form.amount)
                if (amount > returnable(subject, except)) invalid(AMOUNT, "MoreThanRefundable")
                Settled(amount, form.method)
            }

            RefundKind.CANCELLATION -> {
                cancellation(checkNotNull(subject.bill), form.method)
            }

            RefundKind.REBILL -> {
                if (standingPayments(checkNotNull(subject.bill)).any { it.payerReceiptId != null }) throw PaidByPayer()
                Settled(Paise.ZERO)
            }

            RefundKind.REVERSAL -> {
                reversal(checkNotNull(subject.bill), checkNotNull(form.paymentId))
            }

            RefundKind.CREDIT -> {
                val amount = checkNotNull(form.amount)
                if (amount > dues.on(checkNotNull(subject.bill).id)) invalid(AMOUNT, "MoreThanDue")
                Settled(amount)
            }
        }
    }

    /** What cancelling [bill] and its tests gives back by [method], which is named only when there is money to give. */
    private fun cancellation(
        bill: Bill,
        method: PaymentMethod?,
    ): Settled {
        val amount = refundable(bill)
        if (amount > Paise.ZERO && method == null) invalid(METHOD, "Required")
        if (amount == Paise.ZERO && method != null) invalid(METHOD, "NotAllowed")
        return Settled(amount, method)
    }

    /** What reversing payment [id] of [bill] moves; money already given back stays covered by what is left. */
    private fun reversal(
        bill: Bill,
        id: PaymentId,
    ): Settled {
        val payment = standingPayments(bill).find { it.id == id } ?: invalid(PAYMENT, "Unknown")
        if (payment.payerReceiptId != null) throw PaidByPayer()
        if (!payment.method.isReversible) invalid(PAYMENT, "NotAllowed")
        if (payment.amount > refundable(bill)) invalid(PAYMENT, "Refunded")
        return Settled(payment.amount, payment.method, payment.receivedBy)
    }

    /** What may be given back now without cancelling: what a bill paid in full took, or what is left of an advance besides [except]'s. */
    private fun returnable(
        subject: Subject,
        except: Refund?,
    ): Paise {
        val bill = subject.bill
        if (bill != null) {
            if (dues.on(bill.id) > Paise.ZERO) throw BillDue()
            return refundable(bill)
        }
        val advance = checkNotNull(subject.advance)
        val reserved = refunds.reserved(listOf(advance.id))[advance.id] ?: Paise.ZERO
        val spent = advances.spent(listOf(advance.id))[advance.id] ?: Paise.ZERO
        val own = if (except?.status == RefundStatus.PENDING) except.amount else Paise.ZERO
        return advance.amount - spent - reserved + own
    }

    /**
     * The money paid on [bill] less what its refunds gave back. Tax a payer deducted never reached the
     * lab, so it isn't the lab's to give back (ADR-136).
     */
    private fun refundable(bill: Bill): Paise =
        paymentRecords.paid(bill.id) - paymentRecords.taxDeducted(bill.id) - (refunds.refunded(listOf(bill.id))[bill.id] ?: Paise.ZERO)

    private fun standingPayments(bill: Bill): List<Payment> =
        paymentRecords.ofBills(listOf(bill.id))[bill.id].orEmpty().filter { it.reversedAt == null }

    private fun invalid(
        field: String,
        code: String,
    ): Nothing = throw InvalidRefund(listOf(FieldError(field, code)))

    /** Issues [refund] of [subject], by [by] at [at]: checked again, numbered when the payer keeps a copy, and done. */
    private fun issue(
        refund: Refund,
        subject: Subject,
        by: UserId,
        at: Instant,
    ): Refund {
        val asked =
            RefundForm(
                billId = refund.billId,
                advanceId = refund.advanceId,
                kind = refund.kind,
                amount = refund.amount,
                method = refund.method,
                reason = refund.reason,
                paymentId = refund.paymentId,
            )
        if (settled(subject, asked, except = refund).amount != refund.amount) invalid(AMOUNT, "MoreThanRefundable")
        // The money leaves the day of whoever hands it back, or whoever took it by mistake (ADR-056, ADR-139).
        if (refund.method != null) money.checkDayOpen(refund.siteId, refund.countsFor, at)
        val issued = numbered(refund, at).decided(RefundStatus.ISSUED, by, at)
        refunds.decide(issued)
        record("billing.refund.issued", issued)
        when (issued.kind) {
            RefundKind.REFUND -> Unit
            RefundKind.CANCELLATION, RefundKind.REBILL -> cancel(checkNotNull(subject.bill), issued, by, at)
            RefundKind.REVERSAL -> reverse(checkNotNull(subject.bill), issued, at)
            RefundKind.CREDIT -> credit(checkNotNull(subject.bill), issued, at)
        }
        if (issued.kind.givesMoney) {
            events.publishEvent(
                RefundIssued(
                    Ids.new(),
                    TenantContext.current(),
                    at,
                    issued.id,
                    issued.siteId,
                    issued.billId,
                    issued.advanceId,
                    issued.amount,
                ),
            )
        }
        return issued
    }

    /**
     * Cancels [bill] by [refund]. Called off, its tests not yet reported are cancelled (ADR-100), but for
     * those another bill of the visit still charges (ADR-112). To be billed again (ADR-139), they go on,
     * what was paid waits as an advance, and the discount, given for the old prices, is withdrawn.
     */
    private fun cancel(
        bill: Bill,
        refund: Refund,
        by: UserId,
        at: Instant,
    ) {
        dues.clear(bill.id)
        val again = refund.kind == RefundKind.REBILL
        if (again) {
            moves.keep(bill, refundable(bill), by, at)
            discounts.live(bill.visitId)?.let { discount ->
                discounts.decide(discount.decided(DiscountStatus.WITHDRAWN, by, at))
                auditLog.record(
                    AuditEntry(
                        "billing.discount.withdrawn",
                        "billing.discount",
                        discount.id.value,
                        Purpose.BILLING,
                        detail = mapOf("bill" to bill.id.value),
                    ),
                )
            }
        } else {
            val others = bills.ofVisit(bill.visitId).filter { it.id != bill.id }
            val cancelled = refunds.cancelled(others.map { it.id })
            val charged = others.filter { it.id !in cancelled }.flatMap { it.lines }.map { it.line }
            orderItems.cancelUnreported(bill.visitId, refund.reason, except = charged.toSet())
        }
        events.publishEvent(BillCancelled(Ids.new(), TenantContext.current(), at, bill.id, bill.visitId, refund.id, toBillAgain = again))
    }

    /** Takes the payment [refund] names off [bill], which is due again by as much. */
    private fun reverse(
        bill: Bill,
        refund: Refund,
        at: Instant,
    ) {
        paymentRecords.reverse(checkNotNull(refund.paymentId), at)
        dues.raise(bill.id, refund.amount)
    }

    /** Takes [refund]'s credit off what is due on [bill], which may leave it settled. */
    private fun credit(
        bill: Bill,
        refund: Refund,
        at: Instant,
    ) {
        dues.settle(bill.id, refund.amount)
        events.publishEvent(BillCredited(Ids.new(), TenantContext.current(), at, bill.id, bill.visitId, refund.amount, dues.on(bill.id)))
    }

    /** [refund] with its receipt number, from its site's series for the year, when it gives money back or credits the bill. */
    private fun numbered(
        refund: Refund,
        at: Instant,
    ): Refund {
        if (!refund.isNumbered) return refund
        val site = checkNotNull(sites.find(refund.siteId)) { "No site ${refund.siteId}" }
        val prefix = prefixes.forBilling(site)
        val year = FinancialYear.of(at.atZone(IST).toLocalDate())
        // Refused after the number is drawn, the refund rolls back with it, leaving no gap.
        val sequence = refunds.nextNumber(site.id, year)
        if (sequence > RefundTerms.MAX_SEQUENCE) throw SeriesFull()
        return refund.copy(number = RefundTerms.number(prefix, year, sequence), financialYear = year)
    }

    private fun waiting(
        id: RefundId,
        version: Int,
        permission: String = BillingPermissions.APPROVE_REFUNDS,
    ): Refund {
        val refund = refunds.find(id)?.takeIf { policy.allows(permission, it.siteId) } ?: throw ResourceNotFound("refund")
        if (refund.version != version) throw StaleVersion()
        if (refund.status != RefundStatus.PENDING) throw RefundDecided()
        return refund
    }

    private fun decide(
        refund: Refund,
        action: String,
    ): Refund {
        refunds.decide(refund)
        record(action, refund)
        return refund
    }

    private fun allowed(permission: String) {
        entitlements.require(BillingFeatures.BILLS)
        policy.require(permission, Purpose.BILLING)
    }

    private fun currentUser(): UserId = checkNotNull(ActorContext.current().userId) { "Only staff ask for and decide refunds" }

    private fun record(
        action: String,
        refund: Refund,
    ) {
        auditLog.record(
            AuditEntry(
                action,
                "billing.refund",
                refund.id.value,
                Purpose.BILLING,
                detail =
                    listOfNotNull(
                        refund.billId?.let { "bill" to it.value },
                        refund.advanceId?.let { "advance" to it.value },
                        refund.number?.let { "number" to it },
                    ).toMap() +
                        mapOf(
                            "site" to refund.siteId.value,
                            "amountPaise" to refund.amount.value,
                            "kind" to refund.kind.code,
                        ) + listOfNotNull(refund.paymentId?.let { "payment" to it.value }),
            ),
        )
    }

    private companion object {
        /** The request's fields. */
        const val AMOUNT = "amountPaise"
        const val METHOD = "method"
        const val PAYMENT = "paymentId"
    }
}

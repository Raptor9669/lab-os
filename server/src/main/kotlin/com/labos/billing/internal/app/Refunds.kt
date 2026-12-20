package com.labos.billing.internal.app

import com.labos.billing.RefundId
import com.labos.billing.events.BillCancelled
import com.labos.billing.events.RefundIssued
import com.labos.billing.internal.BillingFeatures
import com.labos.billing.internal.BillingPermissions
import com.labos.billing.internal.db.AdvanceRepository
import com.labos.billing.internal.db.BillRepository
import com.labos.billing.internal.db.DueRepository
import com.labos.billing.internal.db.RefundRepository
import com.labos.billing.internal.db.UpiRequestRepository
import com.labos.billing.internal.domain.Advance
import com.labos.billing.internal.domain.Bill
import com.labos.billing.internal.domain.BillDue
import com.labos.billing.internal.domain.FinancialYear
import com.labos.billing.internal.domain.InvalidRefund
import com.labos.billing.internal.domain.OwnRefund
import com.labos.billing.internal.domain.Refund
import com.labos.billing.internal.domain.RefundDecided
import com.labos.billing.internal.domain.RefundForm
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
 * themselves. A refund that cancels its bill gives back everything paid on it. Its bill, or its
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
    private val advances: AdvanceRepository,
    private val refunds: RefundRepository,
    private val dues: DueRepository,
    private val money: DeskMoney,
    private val upis: UpiRequestRepository,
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
        val amount = amount(subject, form)
        val method = if (amount == Paise.ZERO) null else form.method
        val me = currentUser()
        val now = clock.nowMicros()
        val asked =
            Refund(
                id = RefundId(Ids.new()),
                siteId = subject.siteId,
                patientId = subject.patientId,
                billId = subject.bill?.id,
                advanceId = subject.advance?.id,
                cancelsBill = form.cancelBill,
                method = method,
                amount = amount,
                reason = reason,
                status = RefundStatus.PENDING,
                requestedAt = now,
                requestedBy = me,
            )
        refunds.insert(asked)
        record("billing.refund.requested", asked)
        return if (policy.allows(BillingPermissions.APPROVE_REFUNDS, subject.siteId)) issue(asked, subject, me, now) else asked
    }

    /** Issues waiting refund [id] at [version], when someone else asked for it. */
    @Transactional
    fun approve(
        id: RefundId,
        version: Int,
    ): Refund {
        allowed(BillingPermissions.APPROVE_REFUNDS)
        val refund = waiting(id, version)
        val me = currentUser()
        if (refund.requestedBy == me) throw OwnRefund()
        val subject = subjectOf(refund)
        lock(subject)
        return issue(refund, subject, me, clock.nowMicros())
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

    /** What [form] gives back of [subject] now, or why it can't. */
    private fun amount(
        subject: Subject,
        form: RefundForm,
    ): Paise {
        val returnable = returnable(subject, form.cancelBill, except = null)
        val amount = if (form.cancelBill) returnable else checkNotNull(form.amount)
        val errors =
            listOfNotNull(
                if (amount > returnable) FieldError(AMOUNT, "MoreThanRefundable") else null,
                when {
                    !form.cancelBill -> null
                    amount > Paise.ZERO && form.method == null -> FieldError(METHOD, "Required")
                    amount == Paise.ZERO && form.method != null -> FieldError(METHOD, "NotAllowed")
                    else -> null
                },
            )
        if (errors.isNotEmpty()) throw InvalidRefund(errors)
        return amount
    }

    /**
     * What [subject] may give back now: what was paid on a bill, less its issued refunds, when the
     * bill is paid in full or [cancelling]; or what is left of an advance, besides [except]'s own
     * amount while it waits.
     */
    private fun returnable(
        subject: Subject,
        cancelling: Boolean,
        except: Refund?,
    ): Paise {
        val bill = subject.bill
        if (bill != null) {
            if (refunds.cancelled(listOf(bill.id)).isNotEmpty()) throw BillIsCancelled()
            val paid = bills.paid(bill.id)
            if (!cancelling && paid < bill.total) throw BillDue()
            return paid - (refunds.refunded(listOf(bill.id))[bill.id] ?: Paise.ZERO)
        }
        val advance = checkNotNull(subject.advance)
        val reserved = refunds.reserved(listOf(advance.id))[advance.id] ?: Paise.ZERO
        val spent = advances.spent(listOf(advance.id))[advance.id] ?: Paise.ZERO
        val own = if (except?.status == RefundStatus.PENDING) except.amount else Paise.ZERO
        return advance.amount - spent - reserved + own
    }

    /**
     * Issues [refund] of [subject], by [by] at [at]: checked again, numbered when it gives money back,
     * and its bill cancelled when it asks.
     */
    private fun issue(
        refund: Refund,
        subject: Subject,
        by: UserId,
        at: Instant,
    ): Refund {
        val returnable = returnable(subject, refund.cancelsBill, except = refund)
        if (refund.amount > returnable || (refund.cancelsBill && refund.amount != returnable)) {
            throw InvalidRefund(listOf(FieldError(AMOUNT, "MoreThanRefundable")))
        }
        // The desk that asked hands the money back, so it counts in their day (ADR-056).
        if (refund.amount > Paise.ZERO) money.checkDayOpen(refund.siteId, refund.requestedBy, at)
        val issued = numbered(refund, at).decided(RefundStatus.ISSUED, by, at)
        refunds.decide(issued)
        record("billing.refund.issued", issued)
        events.publishEvent(
            RefundIssued(Ids.new(), TenantContext.current(), at, issued.id, issued.siteId, issued.billId, issued.advanceId, issued.amount),
        )
        if (issued.cancelsBill) {
            val bill = checkNotNull(subject.bill)
            dues.clear(bill.id)
            // A cancelled bill can't be replaced, so the visit is called off: its tests not yet reported are cancelled (ADR-100).
            orderItems.cancelUnreported(bill.visitId, issued.reason)
            events.publishEvent(BillCancelled(Ids.new(), TenantContext.current(), at, bill.id, bill.visitId, issued.id))
        }
        return issued
    }

    /** [refund] with its receipt number, from its site's series for the year, when it gives money back. */
    private fun numbered(
        refund: Refund,
        at: Instant,
    ): Refund {
        if (refund.amount == Paise.ZERO) return refund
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
                            "cancelsBill" to refund.cancelsBill,
                        ),
            ),
        )
    }

    private companion object {
        /** The request's fields. */
        const val AMOUNT = "amountPaise"
        const val METHOD = "method"
    }
}

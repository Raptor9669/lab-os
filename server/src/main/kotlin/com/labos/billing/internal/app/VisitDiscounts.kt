package com.labos.billing.internal.app

import com.labos.billing.DiscountId
import com.labos.billing.internal.BillingFeatures
import com.labos.billing.internal.BillingPermissions
import com.labos.billing.internal.db.BillRepository
import com.labos.billing.internal.db.DiscountRepository
import com.labos.billing.internal.domain.Discount
import com.labos.billing.internal.domain.DiscountDecided
import com.labos.billing.internal.domain.DiscountExists
import com.labos.billing.internal.domain.DiscountForm
import com.labos.billing.internal.domain.DiscountOverLimit
import com.labos.billing.internal.domain.DiscountStatus
import com.labos.billing.internal.domain.DiscountTerms
import com.labos.billing.internal.domain.InvalidDiscount
import com.labos.billing.internal.domain.OwnDiscount
import com.labos.billing.internal.domain.VisitAlreadyBilled
import com.labos.orders.VisitId
import com.labos.orders.Visits
import com.labos.platform.ActorContext
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.Entitlements
import com.labos.platform.Ids
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import com.labos.platform.StaleVersion
import com.labos.platform.UserId
import com.labos.platform.nowMicros
import com.labos.pricing.DiscountLimits
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/**
 * Visits' discounts (REQ-BILL-008, ADR-053): the desk asks for one before billing, approved at once
 * within the requester's limit and otherwise by someone else whose limit covers it.
 */
@Service
internal class VisitDiscounts(
    private val entitlements: Entitlements,
    private val policy: Policy,
    private val visits: Visits,
    private val limits: DiscountLimits,
    private val bills: BillRepository,
    private val discounts: DiscountRepository,
    private val auditLog: AuditLog,
    private val clock: Clock,
) {
    /** Asks for [form] on [visitId]'s total: approved at once within the requester's limit, else waiting. */
    @Transactional
    fun request(
        visitId: VisitId,
        form: DiscountForm,
    ): Discount {
        allowed(BillingPermissions.REQUEST_DISCOUNTS)
        // A visit at a site the staff member doesn't bill at is no visit to them.
        val visit =
            visits.find(visitId)?.takeIf { policy.allows(BillingPermissions.REQUEST_DISCOUNTS, it.siteId) }
                ?: throw ResourceNotFound("visit")
        // Under the site's lock, so the visit isn't billed, nor given another discount, meanwhile.
        bills.lockSite(visit.siteId)
        if (bills.isBilled(visit.id)) throw VisitAlreadyBilled()
        if (discounts.live(visit.id) != null) throw DiscountExists()
        val subtotal = visit.subtotal()
        val (amount, reason) = DiscountTerms.checked(form, subtotal)
        val me = currentUser()
        val now = clock.nowMicros()
        val asked =
            Discount(
                id = DiscountId(Ids.new()),
                visitId = visit.id,
                visitNumber = visit.number,
                siteId = visit.siteId,
                subtotal = subtotal,
                percent = form.percent,
                amount = amount,
                reason = reason,
                status = DiscountStatus.PENDING,
                requestedAt = now,
                requestedBy = me,
            )
        val discount =
            if (asked.within(
                    limits.ofCurrentUser(visit.siteId),
                )
            ) {
                asked.copy(status = DiscountStatus.APPROVED, decidedAt = now, decidedBy = me)
            } else {
                asked
            }
        discounts.insert(discount)
        record("billing.discount.requested", discount, "approved" to (discount.status == DiscountStatus.APPROVED))
        return discount
    }

    /** Approves waiting discount [id] at [version], when someone else asked and it is within the approver's limit. */
    @Transactional
    fun approve(
        id: DiscountId,
        version: Int,
    ): Discount {
        allowed(BillingPermissions.APPROVE_DISCOUNTS)
        val discount = waiting(id, version)
        val me = currentUser()
        if (discount.requestedBy == me) throw OwnDiscount()
        if (!discount.within(limits.ofCurrentUser(discount.siteId))) throw DiscountOverLimit()
        return decide(discount.decided(DiscountStatus.APPROVED, me, clock.nowMicros()), "billing.discount.approved")
    }

    /** Refuses waiting discount [id] at [version], with [note] saying why. */
    @Transactional
    fun refuse(
        id: DiscountId,
        version: Int,
        note: String,
    ): Discount {
        allowed(BillingPermissions.APPROVE_DISCOUNTS)
        val trimmed = note.trim()
        DiscountTerms.note("note", trimmed)?.let { throw InvalidDiscount(listOf(it)) }
        val discount = waiting(id, version)
        return decide(discount.decided(DiscountStatus.REFUSED, currentUser(), clock.nowMicros(), trimmed), "billing.discount.refused")
    }

    /** Withdraws discount [id] at [version], waiting or approved, before its visit is billed. */
    @Transactional
    fun withdraw(
        id: DiscountId,
        version: Int,
    ): Discount {
        allowed(BillingPermissions.REQUEST_DISCOUNTS)
        val discount = visible(id, BillingPermissions.REQUEST_DISCOUNTS)
        // Under the site's lock, so the visit isn't billed with it meanwhile.
        bills.lockSite(discount.siteId)
        if (discount.version != version) throw StaleVersion()
        if (!discount.live) throw DiscountDecided()
        if (bills.isBilled(discount.visitId)) throw VisitAlreadyBilled()
        return decide(discount.decided(DiscountStatus.WITHDRAWN, currentUser(), clock.nowMicros()), "billing.discount.withdrawn")
    }

    private fun waiting(
        id: DiscountId,
        version: Int,
    ): Discount {
        val discount = visible(id, BillingPermissions.APPROVE_DISCOUNTS)
        if (discount.version != version) throw StaleVersion()
        if (discount.status != DiscountStatus.PENDING) throw DiscountDecided()
        return discount
    }

    /** Discount [id], when it is at a site the staff member holds [permission] for: elsewhere it is no discount to them. */
    private fun visible(
        id: DiscountId,
        permission: String,
    ): Discount = discounts.find(id)?.takeIf { policy.allows(permission, it.siteId) } ?: throw ResourceNotFound("discount")

    private fun decide(
        discount: Discount,
        action: String,
    ): Discount {
        discounts.decide(discount)
        record(action, discount)
        return discount
    }

    private fun allowed(permission: String) {
        entitlements.require(BillingFeatures.BILLS)
        policy.require(permission, Purpose.BILLING)
    }

    private fun currentUser(): UserId = checkNotNull(ActorContext.current().userId) { "Only staff decide discounts" }

    private fun record(
        action: String,
        discount: Discount,
        vararg extra: Pair<String, Any>,
    ) {
        auditLog.record(
            AuditEntry(
                action,
                "billing.discount",
                discount.id.value,
                Purpose.BILLING,
                detail =
                    mapOf(
                        "visit" to discount.visitId.value,
                        "site" to discount.siteId.value,
                        "amountPaise" to discount.amount.value,
                        "subtotalPaise" to discount.subtotal.value,
                    ) + extra,
            ),
        )
    }
}

package com.labos.billing.internal.app

import com.labos.billing.internal.BillingFeatures
import com.labos.billing.internal.BillingPermissions
import com.labos.billing.internal.db.DiscountRepository
import com.labos.billing.internal.domain.Discount
import com.labos.billing.internal.domain.DiscountStatus
import com.labos.orders.VisitId
import com.labos.platform.ActorContext
import com.labos.platform.Entitlements
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.SiteId
import com.labos.platform.StaffNames
import com.labos.platform.UserId
import com.labos.pricing.DiscountLimits
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** A discount with what its screen shows besides: who acted, and whether the staff member may approve it now. */
internal data class DiscountDetails(
    val discount: Discount,
    val staffNames: Map<UserId, String>,
    val approvable: Boolean,
)

/** The current lab's discounts, at the sites the staff member works at: a discount elsewhere is no discount to them. */
@Service
internal class FindDiscounts(
    private val entitlements: Entitlements,
    private val policy: Policy,
    private val discounts: DiscountRepository,
    private val limits: DiscountLimits,
    private val names: StaffNames,
) {
    /** Every discount asked for on [visit], newest first. */
    @Transactional(readOnly = true)
    fun ofVisit(visit: VisitId): List<DiscountDetails> {
        allowed(BillingPermissions.VIEW_BILLS)
        return details(discounts.ofVisit(visit).filter { policy.allows(BillingPermissions.VIEW_BILLS, it.siteId) })
    }

    /** Every discount waiting at the sites the staff member approves at, oldest first (REQ-BILL-008). */
    @Transactional(readOnly = true)
    fun pending(): List<DiscountDetails> {
        allowed(BillingPermissions.APPROVE_DISCOUNTS)
        return details(discounts.pending().filter { policy.allows(BillingPermissions.APPROVE_DISCOUNTS, it.siteId) })
    }

    /** [discounts] as their screen shows them; also for one just asked for or decided. */
    @Transactional(readOnly = true)
    fun details(discounts: List<Discount>): List<DiscountDetails> {
        if (discounts.isEmpty()) return emptyList()
        val staffNames = names.of(discounts.flatMap { listOfNotNull(it.requestedBy, it.decidedBy) }.toSet())
        val me = ActorContext.current().userId
        val limitAt = mutableMapOf<SiteId, Int>()
        return discounts.map { discount ->
            val approvable =
                discount.status == DiscountStatus.PENDING &&
                    discount.requestedBy != me &&
                    policy.allows(BillingPermissions.APPROVE_DISCOUNTS, discount.siteId) &&
                    discount.within(limitAt.getOrPut(discount.siteId) { limits.ofCurrentUser(discount.siteId) })
            DiscountDetails(discount, staffNames, approvable)
        }
    }

    private fun allowed(permission: String) {
        entitlements.requireReadable(BillingFeatures.BILLS)
        policy.require(permission, Purpose.BILLING)
    }
}

package com.labos.billing.internal.app

import com.labos.billing.AdvanceId
import com.labos.billing.BillId
import com.labos.billing.RefundId
import com.labos.billing.internal.BillingFeatures
import com.labos.billing.internal.BillingPermissions
import com.labos.billing.internal.db.AdvanceRepository
import com.labos.billing.internal.db.BillRepository
import com.labos.billing.internal.db.RefundRepository
import com.labos.billing.internal.db.Voucher
import com.labos.billing.internal.domain.Refund
import com.labos.billing.internal.domain.RefundStatus
import com.labos.platform.ActorContext
import com.labos.platform.Entitlements
import com.labos.platform.LabDetails
import com.labos.platform.Labs
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import com.labos.platform.SiteDetails
import com.labos.platform.SiteId
import com.labos.platform.Sites
import com.labos.platform.StaffNames
import com.labos.platform.UserId
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** A refund with what its screen and receipt show besides. */
internal data class RefundDetails(
    val refund: Refund,
    val supplier: LabDetails,
    val site: SiteDetails,
    /** Its bill's or its advance's number, with the patient as it recorded them. */
    val voucher: Voucher,
    val staffNames: Map<UserId, String>,
    /** Whether the staff member may approve it now: it waits, someone else asked, and they approve refunds at its site. */
    val approvable: Boolean,
)

/** Refunds as staff at their sites see them (ADR-055): one elsewhere is no refund to them. */
@Service
internal class FindRefunds(
    private val entitlements: Entitlements,
    private val policy: Policy,
    private val refunds: RefundRepository,
    private val bills: BillRepository,
    private val advances: AdvanceRepository,
    private val sites: Sites,
    private val labs: Labs,
    private val names: StaffNames,
) {
    @Transactional(readOnly = true)
    fun get(id: RefundId): RefundDetails {
        allowed(BillingPermissions.VIEW_BILLS)
        val refund = refunds.find(id)?.takeIf { visible(it.siteId) } ?: throw ResourceNotFound("refund")
        return details(listOf(refund)).single()
    }

    /** [bill]'s refunds, newest first. */
    @Transactional(readOnly = true)
    fun ofBill(bill: BillId): List<RefundDetails> {
        allowed(BillingPermissions.VIEW_BILLS)
        return bills.find(bill)?.takeIf { visible(it.siteId) }?.let { details(refunds.ofBill(bill)) } ?: emptyList()
    }

    /** [advance]'s refunds, newest first. */
    @Transactional(readOnly = true)
    fun ofAdvance(advance: AdvanceId): List<RefundDetails> {
        allowed(BillingPermissions.VIEW_BILLS)
        return advances.find(advance)?.takeIf { visible(it.siteId) }?.let { details(refunds.ofAdvance(advance)) } ?: emptyList()
    }

    /** The refunds waiting at the sites the staff member approves refunds at, oldest first. */
    @Transactional(readOnly = true)
    fun pending(): List<RefundDetails> {
        allowed(BillingPermissions.APPROVE_REFUNDS)
        return details(refunds.pending().filter { policy.allows(BillingPermissions.APPROVE_REFUNDS, it.siteId) })
    }

    /** [refunds] as their screen shows them; also for one just asked for or decided. */
    @Transactional(readOnly = true)
    fun details(refunds: List<Refund>): List<RefundDetails> {
        if (refunds.isEmpty()) return emptyList()
        val billVouchers = bills.vouchers(refunds.mapNotNull { it.billId }.toSet())
        val advanceVouchers = advances.vouchers(refunds.mapNotNull { it.advanceId }.toSet())
        val siteDetails: Map<SiteId, SiteDetails> =
            refunds.map { it.siteId }.distinct().associateWith { checkNotNull(sites.find(it)) { "No site $it" } }
        val staffNames = names.of(refunds.flatMap { listOfNotNull(it.requestedBy, it.decidedBy) }.toSet())
        val supplier = labs.current()
        val me = ActorContext.current().userId
        return refunds.map { refund ->
            RefundDetails(
                refund = refund,
                supplier = supplier,
                site = siteDetails.getValue(refund.siteId),
                voucher = refund.billId?.let(billVouchers::getValue) ?: advanceVouchers.getValue(checkNotNull(refund.advanceId)),
                staffNames = staffNames,
                approvable =
                    refund.status == RefundStatus.PENDING &&
                        refund.requestedBy != me &&
                        policy.allows(BillingPermissions.APPROVE_REFUNDS, refund.siteId),
            )
        }
    }

    private fun visible(site: SiteId): Boolean = policy.allows(BillingPermissions.VIEW_BILLS, site)

    private fun allowed(permission: String) {
        entitlements.require(BillingFeatures.BILLS)
        policy.require(permission, Purpose.BILLING)
    }
}

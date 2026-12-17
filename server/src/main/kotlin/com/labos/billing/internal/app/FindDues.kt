package com.labos.billing.internal.app

import com.labos.billing.internal.BillingFeatures
import com.labos.billing.internal.BillingPermissions
import com.labos.billing.internal.db.DueBill
import com.labos.billing.internal.db.DueRepository
import com.labos.billing.internal.db.DueSummary
import com.labos.identity.PatientId
import com.labos.platform.Entitlements
import com.labos.platform.Paise
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.SiteDetails
import com.labos.platform.SiteId
import com.labos.platform.Sites
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** The oldest bills due, with their sites, and how many are due and what is due on them all. */
internal data class Dues(
    val bills: List<DueBill>,
    val sites: Map<SiteId, SiteDetails>,
    val summary: DueSummary,
)

/** The bills due at the staff member's sites (REQ-BILL-011, ADR-054): a bill elsewhere is no bill to them. */
@Service
internal class FindDues(
    private val entitlements: Entitlements,
    private val policy: Policy,
    private val sites: Sites,
    private val dues: DueRepository,
) {
    /** The oldest bills due, at most [MAX_LISTED], at [site] or every site the staff member sees bills at, and for [patient] when given. */
    @Transactional(readOnly = true)
    fun list(
        site: SiteId?,
        patient: PatientId?,
    ): Dues {
        entitlements.require(BillingFeatures.BILLS)
        policy.require(BillingPermissions.VIEW_BILLS, Purpose.BILLING)
        val visible =
            sites
                .all()
                .filter { (site == null || it.id == site) && policy.allows(BillingPermissions.VIEW_BILLS, it.id) }
                .associateBy { it.id }
        if (visible.isEmpty()) return Dues(emptyList(), emptyMap(), DueSummary(0, Paise.ZERO))
        return Dues(dues.oldest(visible.keys, patient, MAX_LISTED), visible, dues.summary(visible.keys, patient))
    }

    private companion object {
        const val MAX_LISTED = 200
    }
}

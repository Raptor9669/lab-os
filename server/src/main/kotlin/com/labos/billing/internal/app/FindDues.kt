package com.labos.billing.internal.app

import com.labos.billing.internal.BillingFeatures
import com.labos.billing.internal.BillingPermissions
import com.labos.billing.internal.db.DueBill
import com.labos.billing.internal.db.DueFilter
import com.labos.billing.internal.db.DueRepository
import com.labos.billing.internal.db.DueSummary
import com.labos.billing.internal.domain.PayerReceiptTerms
import com.labos.identity.PatientId
import com.labos.identity.PatientRecords
import com.labos.identity.Patients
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
    private val patients: Patients,
) {
    /**
     * The oldest bills due, at most [MAX_LISTED], at [site] or every site the staff member sees bills
     * at, and for the person [patient] is when given, any of their records (ADR-059), and naming
     * [rateCard] when given, whose payer settles them, at most [MAX_OF_PAYER] (ADR-136); or the one bill
     * numbered [number] (ADR-139).
     */
    @Transactional(readOnly = true)
    fun list(
        site: SiteId?,
        patient: PatientId?,
        rateCard: String? = null,
        number: String? = null,
    ): Dues {
        entitlements.requireReadable(BillingFeatures.BILLS)
        policy.require(BillingPermissions.VIEW_BILLS, Purpose.BILLING)
        val visible =
            sites
                .all()
                .filter { (site == null || it.id == site) && policy.allows(BillingPermissions.VIEW_BILLS, it.id) }
                .associateBy { it.id }
        if (visible.isEmpty()) return Dues(emptyList(), emptyMap(), DueSummary(0, Paise.ZERO))
        val records = patient?.let { (patients.records(it) ?: PatientRecords(it)).all }
        val chosen = DueFilter(visible.keys, records, rateCard, number?.trim()?.uppercase())
        return Dues(dues.oldest(chosen, if (rateCard == null) MAX_LISTED else MAX_OF_PAYER), visible, dues.summary(chosen))
    }

    private companion object {
        const val MAX_LISTED = 200

        /** As many as one receipt of a payer covers, so one transfer settles them all. */
        const val MAX_OF_PAYER = PayerReceiptTerms.MAX_LINES
    }
}

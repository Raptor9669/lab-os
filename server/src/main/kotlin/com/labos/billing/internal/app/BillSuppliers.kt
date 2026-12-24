package com.labos.billing.internal.app

import com.labos.billing.internal.BillingFeatures
import com.labos.billing.internal.BillingPermissions
import com.labos.billing.internal.db.BillWordingRepository
import com.labos.billing.internal.domain.BillRegistration
import com.labos.billing.internal.domain.BillSupplier
import com.labos.billing.internal.domain.BillWording
import com.labos.billing.internal.domain.BillWordings
import com.labos.platform.ActorContext
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.Entitlements
import com.labos.platform.Labs
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.RegistrationDocument
import com.labos.platform.ResourceNotFound
import com.labos.platform.RulePacks
import com.labos.platform.SiteDetails
import com.labos.platform.SiteId
import com.labos.platform.Sites
import com.labos.platform.nowMicros
import org.springframework.stereotype.Component
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/**
 * What the lab's money documents say of it (REQ-BILL-019, ADR-135): its legal name, and its site's
 * address, GSTIN, registration where the state's rule-pack puts one on bills, and wording. A bill copies
 * it when issued; a receipt, which acknowledges money and is no tax document, shows it as it stands.
 */
@Component
internal class BillSuppliers(
    private val labs: Labs,
    private val rulePacks: RulePacks,
    private val wordings: BillWordingRepository,
) {
    fun of(site: SiteDetails): BillSupplier {
        val rules = rulePacks.forSite(site.id)
        val label = rules.establishmentRegistration?.label?.takeIf { rules.showsRegistrationOn(RegistrationDocument.BILL) }
        val number = site.registrationNumber
        return BillSupplier(
            legalName = labs.current().legalName,
            address = site.address,
            gstin = site.gstin,
            registration = if (label != null && number != null) BillRegistration(label, number) else null,
            wording = wordings.find(site.id),
        )
    }

    fun of(sites: Collection<SiteDetails>): Map<SiteId, BillSupplier> = sites.associate { it.id to of(it) }
}

/** A site with what its next bill will say of the lab. */
internal data class SiteWording(
    val site: SiteDetails,
    val wording: BillWording,
)

/** The lab admin's view and setting of what each site's bills say besides (REQ-BILL-019, ADR-135). */
@Service
internal class BillWordingSettings(
    private val entitlements: Entitlements,
    private val policy: Policy,
    private val sites: Sites,
    private val wordings: BillWordingRepository,
    private val auditLog: AuditLog,
    private val clock: Clock,
) {
    @Transactional(readOnly = true)
    fun list(): List<SiteWording> {
        allowed()
        val set = wordings.all()
        return sites.all().map { SiteWording(it, set[it.id] ?: BillWording()) }
    }

    /** Gives [siteId]'s bills [wording] from now on; those already issued keep theirs. */
    @Transactional
    fun set(
        siteId: SiteId,
        wording: BillWording,
    ): SiteWording {
        allowed()
        val site = sites.find(siteId)?.takeIf { policy.allows(BillingPermissions.MANAGE_WORDING, it.id) } ?: throw ResourceNotFound("site")
        val checked = BillWordings.checked(wording)
        wordings.save(site.id, checked, clock.nowMicros(), ActorContext.current().userId)
        auditLog.record(
            AuditEntry(
                "billing.wording.set",
                "billing.wording",
                site.id.value,
                Purpose.BILLING,
                detail = mapOf("sacCode" to checked.sacCode, "statement" to (checked.statement != null)),
            ),
        )
        return SiteWording(site, checked)
    }

    private fun allowed() {
        entitlements.require(BillingFeatures.BILLS)
        policy.require(BillingPermissions.MANAGE_WORDING, Purpose.BILLING)
    }
}

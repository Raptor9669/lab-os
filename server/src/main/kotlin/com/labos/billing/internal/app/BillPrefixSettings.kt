package com.labos.billing.internal.app

import com.labos.billing.internal.BillingFeatures
import com.labos.billing.internal.BillingPermissions
import com.labos.billing.internal.db.AdvanceRepository
import com.labos.billing.internal.db.BillPrefixRepository
import com.labos.billing.internal.db.BillRepository
import com.labos.billing.internal.domain.BillNumbers
import com.labos.billing.internal.domain.BillPrefix
import com.labos.billing.internal.domain.FinancialYear
import com.labos.billing.internal.domain.InvalidPrefix
import com.labos.billing.internal.domain.PrefixFixed
import com.labos.platform.ActorContext
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.Entitlements
import com.labos.platform.FieldError
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import com.labos.platform.SiteDetails
import com.labos.platform.SiteId
import com.labos.platform.Sites
import com.labos.platform.nowMicros
import com.labos.platform.todayInIst
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/** A site with how its bill numbers start. */
internal data class SitePrefix(
    val site: SiteDetails,
    /** Null when the site has no prefix and can't bill. */
    val prefix: BillPrefix?,
    /** Whether the site has issued a bill, which fixes its prefix. */
    val fixed: Boolean,
    /** The number its next bill would have now. */
    val nextNumber: String?,
)

/** The lab admin's view and setting of each site's bill prefix (REQ-BILL-005, ADR-040). */
@Service
internal class BillPrefixSettings(
    private val entitlements: Entitlements,
    private val policy: Policy,
    private val sites: Sites,
    private val sitePrefixes: SitePrefixes,
    private val prefixes: BillPrefixRepository,
    private val bills: BillRepository,
    private val advances: AdvanceRepository,
    private val auditLog: AuditLog,
    private val clock: Clock,
) {
    @Transactional(readOnly = true)
    fun list(): List<SitePrefix> {
        allowed()
        return described(sites.all())
    }

    /** Gives [siteId] the prefix [text], until its first bill. */
    @Transactional
    fun set(
        siteId: SiteId,
        text: String,
    ): SitePrefix {
        allowed()
        val site = sites.find(siteId)?.takeIf { policy.allows(BillingPermissions.MANAGE_PREFIXES, it.id) } ?: throw ResourceNotFound("site")
        val prefix = BillPrefix.parse(text) ?: throw InvalidPrefix(listOf(FieldError(PREFIX, "Format")))
        bills.lockSite(site.id)
        prefixes.lockPrefixes()
        if (numbered(site.id)) throw PrefixFixed()
        val others = sites.all().filter { it.id != site.id }
        val holder = prefixes.siteWith(prefix)
        if ((holder != null && holder != site.id) || others.any { it.code == prefix.value }) {
            throw InvalidPrefix(listOf(FieldError(PREFIX, "Taken")))
        }
        prefixes.save(site.id, prefix, clock.nowMicros(), ActorContext.current().userId)
        auditLog.record(
            AuditEntry(
                "billing.prefix.set",
                "billing.prefix",
                site.id.value,
                Purpose.BILLING,
                detail = mapOf("prefix" to prefix.value),
            ),
        )
        return described(listOf(site)).single()
    }

    private fun described(sites: List<SiteDetails>): List<SitePrefix> {
        val current = sitePrefixes.current(sites)
        val year = FinancialYear.of(clock.todayInIst())
        val lastNumbers = bills.lastNumbers(year)
        return sites.map { site ->
            val prefix = current[site.id]
            val next = (lastNumbers[site.id] ?: 0) + 1
            SitePrefix(
                site = site,
                prefix = prefix,
                fixed = numbered(site.id),
                nextNumber = prefix?.takeIf { next <= BillNumbers.MAX_SEQUENCE }?.let { BillNumbers.of(it, year, next) },
            )
        }
    }

    private fun allowed() {
        entitlements.require(BillingFeatures.BILLS)
        policy.require(BillingPermissions.MANAGE_PREFIXES, Purpose.BILLING)
    }

    /** Whether [site] has issued a bill or taken an advance, either of which fixes its prefix (ADR-054). */
    private fun numbered(site: SiteId): Boolean = bills.hasBills(site) || advances.hasAdvances(site)

    private companion object {
        /** The request's field. */
        const val PREFIX = "prefix"
    }
}

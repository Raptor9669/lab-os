package com.labos.platform.internal.app

import com.labos.platform.AttentionItem
import com.labos.platform.AttentionKind
import com.labos.platform.AttentionSource
import com.labos.platform.Policy
import com.labos.platform.RulePacks
import com.labos.platform.SiteDetails
import com.labos.platform.Sites
import com.labos.platform.internal.PlatformPermissions
import org.springframework.stereotype.Component
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** What waits for the staff member, from every module (REQ-PLAT-032, ADR-150): found afresh each time, so nothing goes stale. */
@Service
internal class FindAttention(
    private val sources: List<AttentionSource>,
) {
    @Transactional(readOnly = true)
    fun items(): List<AttentionItem> = sources.flatMap { it.items() }.filter { it.count > 0 }.sortedBy { it.kind.ordinal }
}

/** An open site's bills and reports need its address, and its registration number where its state's law asks for one (REQ-PLAT-022). */
@Component
internal class SiteAttention(
    private val policy: Policy,
    private val sites: Sites,
    private val rulePacks: RulePacks,
) : AttentionSource {
    override fun items(): List<AttentionItem> {
        if (!policy.allows(PlatformPermissions.MANAGE_SITES)) return emptyList()
        return listOf(AttentionItem(AttentionKind.SET_UP_SITE, sites.all().count { it.open && it.unfinished() }))
    }

    private fun SiteDetails.unfinished(): Boolean =
        address == null || (registrationNumber == null && rulePacks.forSite(id).establishmentRegistration != null)
}

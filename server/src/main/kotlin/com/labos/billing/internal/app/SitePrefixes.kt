package com.labos.billing.internal.app

import com.labos.billing.internal.db.BillPrefixRepository
import com.labos.billing.internal.domain.BillPrefix
import com.labos.billing.internal.domain.PrefixRequired
import com.labos.platform.ActorContext
import com.labos.platform.SiteDetails
import com.labos.platform.SiteId
import com.labos.platform.nowMicros
import org.springframework.stereotype.Component
import java.time.Clock

/**
 * Which prefix each site bills under (ADR-040): the one the lab admin set, or else the site's code
 * when it has at most four characters and no other site holds it.
 */
@Component
internal class SitePrefixes(
    private val prefixes: BillPrefixRepository,
    private val clock: Clock,
) {
    /** Each of [sites]' prefix now, or null for a site that has none and can't bill. */
    fun current(sites: List<SiteDetails>): Map<SiteId, BillPrefix?> {
        val held = prefixes.all()
        val holders = held.entries.associate { (site, prefix) -> prefix to site }
        return sites.associate { site ->
            site.id to (held[site.id] ?: BillPrefix.ofSiteCode(site.code)?.takeIf { it !in holders })
        }
    }

    /**
     * The prefix [site] bills under. A site billing under its code keeps it from then on, so no
     * other site can take it. Call it holding the site's lock.
     */
    fun forBilling(site: SiteDetails): BillPrefix {
        prefixes.find(site.id)?.let { return it }
        val code = BillPrefix.ofSiteCode(site.code) ?: throw PrefixRequired()
        prefixes.lockPrefixes()
        if (prefixes.siteWith(code) != null) throw PrefixRequired()
        prefixes.save(site.id, code, clock.nowMicros(), ActorContext.current().userId)
        return code
    }
}

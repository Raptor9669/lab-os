package com.labos.platform.internal.app

import com.labos.platform.RulePack
import com.labos.platform.RulePacks
import com.labos.platform.SiteId
import com.labos.platform.internal.db.SiteRepository
import com.labos.platform.internal.rulepacks.RulePackCatalogue
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/**
 * Each site's rule-pack (ADR-045): the newest version of its state's pack, or of the national pack
 * where its state has none. Until the ops console moves sites from one version to the next, a new
 * version applies from the deployment that brings it; documents record the version they followed.
 */
@Service
internal class SiteRulePacks(
    private val catalogue: RulePackCatalogue,
    private val sites: SiteRepository,
) : RulePacks {
    @Transactional(readOnly = true)
    override fun forSite(site: SiteId): RulePack {
        val found = requireNotNull(sites.findById(site)) { "Site $site isn't the current lab's" }
        return catalogue.forState(found.stateCode)
    }

    override fun forState(stateCode: String): RulePack = catalogue.forState(stateCode)
}

package com.labos.platform.internal.app

import com.labos.platform.SiteDetails
import com.labos.platform.SiteId
import com.labos.platform.Sites
import com.labos.platform.internal.db.SiteRepository
import com.labos.platform.internal.db.jooq.tables.records.SiteRecord
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** Answers other modules with the current lab's sites. */
@Service
internal class SiteDirectory(
    private val sites: SiteRepository,
) : Sites {
    @Transactional(readOnly = true)
    override fun find(site: SiteId): SiteDetails? = sites.findById(site)?.let(::toDetails)

    @Transactional(readOnly = true)
    override fun all(): List<SiteDetails> = sites.findAll().map(::toDetails)

    private fun toDetails(site: SiteRecord): SiteDetails = SiteDetails(SiteId(site.id), site.code, site.name, open = site.status == OPEN)

    private companion object {
        const val OPEN = "active"
    }
}

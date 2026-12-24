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

    private fun toDetails(site: SiteRecord): SiteDetails =
        SiteDetails(
            id = SiteId(site.id),
            code = site.code,
            name = site.name,
            open = site.status == SiteRules.OPEN,
            address = site.address,
            registrationNumber = site.registrationNumber,
            gstin = site.gstin,
        )
}

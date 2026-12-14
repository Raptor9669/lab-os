package com.labos.platform.internal.app

import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.SiteId
import com.labos.platform.internal.PlatformPermissions
import com.labos.platform.internal.db.SiteRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate

/** One of the lab's sites. */
internal data class LabSite(
    val id: SiteId,
    val code: String,
    val name: String,
    val stateCode: String,
    val pincode: String,
    val open: Boolean,
)

/** The current lab's sites (implementation guide §22.3). */
@Service
internal class LabSites(
    private val sites: SiteRepository,
    private val policy: Policy,
    transactionManager: PlatformTransactionManager,
) {
    private val readOnly = TransactionTemplate(transactionManager).apply { isReadOnly = true }

    /** Every site, open or closed, by code. */
    fun all(purpose: Purpose): List<LabSite> {
        policy.require(PlatformPermissions.VIEW_SITES, purpose)
        return readOnly
            .execute { sites.findAll() }
            .orEmpty()
            .map { LabSite(SiteId(it.id), it.code, it.name, it.stateCode, it.pincode, open = it.status == "active") }
    }
}

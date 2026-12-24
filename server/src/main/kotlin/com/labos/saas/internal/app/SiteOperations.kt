package com.labos.saas.internal.app

import com.labos.platform.Idempotency
import com.labos.platform.IdempotentResponse
import com.labos.platform.ManagedSite
import com.labos.platform.NewSite
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import com.labos.platform.SiteChange
import com.labos.platform.SiteId
import com.labos.platform.SiteManagement
import com.labos.platform.TenantContext
import com.labos.platform.TenantId
import com.labos.platform.Tenants
import com.labos.platform.execute
import com.labos.saas.internal.SaasPermissions
import org.springframework.stereotype.Service
import java.util.UUID

/** What adding a site returns, and what a retry with the same key gets again. */
internal data class SiteReceipt(
    val siteId: UUID,
)

/**
 * A lab's sites, for our own team in the ops console (REQ-PLAT-031, ADR-146): adding a branch, and
 * renaming, moving, closing or opening one. Each works inside that lab's own tenant context.
 */
@Service
internal class SiteOperations(
    private val tenants: Tenants,
    private val sites: SiteManagement,
    private val idempotency: Idempotency,
    private val policy: Policy,
) {
    fun all(lab: TenantId): List<ManagedSite> {
        policy.require(SaasPermissions.VIEW_LABS, Purpose.SUPPORT)
        return within(lab) { sites.all() }
    }

    /** Opens [site] at [lab], once for each [idempotencyKey]. */
    fun add(
        idempotencyKey: UUID,
        lab: TenantId,
        site: NewSite,
    ): IdempotentResponse<ManagedSite> {
        policy.require(SaasPermissions.MANAGE_SITES, Purpose.SUPPORT)
        return within(lab) {
            val receipt =
                idempotency.execute(idempotencyKey, ADD_OPERATION, site) {
                    IdempotentResponse.created(SiteReceipt(sites.add(site).id.value))
                }
            val added = sites.all().first { it.id.value == receipt.body.siteId }
            IdempotentResponse(receipt.status, added, receipt.replayed)
        }
    }

    fun change(
        lab: TenantId,
        site: SiteId,
        change: SiteChange,
        expectedVersion: Int,
    ): ManagedSite {
        policy.require(SaasPermissions.MANAGE_SITES, Purpose.SUPPORT)
        return within(lab) { sites.change(site, change, expectedVersion) }
    }

    private fun <T> within(
        lab: TenantId,
        work: () -> T,
    ): T {
        if (tenants.find(lab) == null) throw ResourceNotFound("saas.lab")
        return TenantContext.runAs(lab, work)
    }

    private companion object {
        const val ADD_OPERATION = "saas.site.add"
    }
}

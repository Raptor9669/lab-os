package com.labos.test

import com.labos.platform.Actor
import com.labos.platform.ActorContext
import com.labos.platform.TenantContext
import com.labos.platform.internal.app.NewSite
import com.labos.platform.internal.app.NewStaffMember
import com.labos.platform.internal.app.ProvisionTenant
import com.labos.platform.internal.app.ProvisionedTenant
import com.labos.platform.internal.app.TenantProvisioning
import org.springframework.stereotype.Component
import java.util.UUID

/** Creates throwaway tenants, so every test works in its own tenant and needs no clean-up. */
@Component
class TestTenants(
    private val provisioning: TenantProvisioning,
) {
    fun create(name: String = "Test Lab"): ProvisionedTenant {
        val suffix = UUID.randomUUID().toString().take(SUFFIX_LENGTH)
        return provisioning.provision(
            ProvisionTenant(
                slug = "test-$suffix",
                legalName = "$name Private Limited",
                displayName = name,
                firstSite = NewSite(code = "MAIN", name = "$name Main Lab", stateCode = "IN-HR", pincode = "122001"),
                firstAdmin = NewStaffMember(subject = "kc-$suffix", displayName = "Admin $suffix", email = null),
            ),
        )
    }

    private companion object {
        const val SUFFIX_LENGTH = 12
    }
}

/** Runs [block] as the tenant's lab admin, the way a request from that admin would run. */
fun <T> ProvisionedTenant.asAdmin(block: () -> T): T =
    TenantContext.runAs(tenantId) { ActorContext.runAs(Actor.user(adminUserId, siteId), block) }

/** Runs [block] as the system, for the tenant, the way a job would run. */
fun <T> ProvisionedTenant.asSystem(block: () -> T): T = TenantContext.runAs(tenantId) { ActorContext.runAs(Actor.SYSTEM, block) }

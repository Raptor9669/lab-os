package com.labos.platform.internal.app

import com.labos.platform.Actor
import com.labos.platform.ActorContext
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.BusinessRuleViolation
import com.labos.platform.SiteId
import com.labos.platform.StandardRole
import com.labos.platform.TenantContext
import com.labos.platform.TenantId
import com.labos.platform.UserId
import com.labos.platform.atUtc
import com.labos.platform.internal.db.AppUserRepository
import com.labos.platform.internal.db.RoleGrantRepository
import com.labos.platform.internal.db.SiteRepository
import com.labos.platform.internal.db.TenantRepository
import com.labos.platform.nowMicros
import org.springframework.stereotype.Service
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock

/** A new lab business, with its first site and the lab admin who sets up the rest (guide §24.2). */
data class ProvisionTenant(
    val slug: String,
    val legalName: String,
    val displayName: String,
    val firstSite: NewSite,
    val firstAdmin: NewStaffMember,
)

data class NewSite(
    val code: String,
    val name: String,
    val stateCode: String,
    val pincode: String,
)

data class NewStaffMember(
    val displayName: String,
    /** Where Keycloak sends the invitation to set a password, and the person's username. */
    val email: String,
)

data class ProvisionedTenant(
    val tenantId: TenantId,
    val siteId: SiteId,
    val adminUserId: UserId,
    /** The lab admin's Keycloak user ID. */
    val adminSubject: String,
)

/**
 * Creates a tenant (implementation guide §22.3). Our own team runs it during onboarding; it is
 * never exposed to labs.
 *
 * Keycloak comes first: the lab's organization, the admin's account, invited to set a password,
 * and their membership. Each step there is idempotent, so a failure is finished by provisioning
 * again, and until the tenant exists here the organization lets nobody in.
 *
 * The new tenant's ID is then set as the tenant context before the transaction begins, so
 * row-level security accepts the site, user and grant rows, and they all commit or none does.
 */
@Service
class TenantProvisioning internal constructor(
    private val directory: StaffDirectory,
    private val transactions: TransactionTemplate,
    private val tenants: TenantRepository,
    private val sites: SiteRepository,
    private val users: AppUserRepository,
    private val grants: RoleGrantRepository,
    private val auditLog: AuditLog,
    private val clock: Clock,
) {
    fun provision(
        command: ProvisionTenant,
        actor: Actor = Actor.SYSTEM,
    ): ProvisionedTenant {
        if (tenants.existsBySlug(command.slug)) {
            throw BusinessRuleViolation("PLATFORM_TENANT_SLUG_TAKEN", "A tenant with this slug already exists")
        }
        directory.ensureOrganization(command.slug, command.displayName)
        val adminSubject = command.firstAdmin.let { directory.ensurePerson(it.email, it.displayName) }
        directory.addMember(command.slug, adminSubject)

        val tenantId = TenantId.new()
        return TenantContext.runAs(tenantId) {
            ActorContext.runAs(actor) {
                requireNotNull(transactions.execute { create(tenantId, command, adminSubject, actor) })
            }
        }
    }

    private fun create(
        tenantId: TenantId,
        command: ProvisionTenant,
        adminSubject: String,
        actor: Actor,
    ): ProvisionedTenant {
        val now = clock.nowMicros().atUtc()
        val by = actor.userId?.value
        tenants.insert(tenantId, command.slug, command.legalName, command.displayName, now)
        auditLog.record(AuditEntry("platform.tenant.provisioned", "platform.tenant", tenantId.value, purpose = null))

        val siteId = SiteId.new()
        command.firstSite.let { sites.insert(siteId, it.code, it.name, it.stateCode, it.pincode, now, by) }
        auditLog.record(AuditEntry("platform.site.created", "platform.site", siteId.value, purpose = null))

        val adminId = UserId.new()
        command.firstAdmin.let { users.insert(adminId, adminSubject, it.displayName, it.email, now, by) }
        auditLog.record(AuditEntry("platform.user.created", "platform.app-user", adminId.value, purpose = null))

        val grantId = grants.grant(adminId, StandardRole.LAB_ADMIN, siteId = null, now, by)
        auditLog.record(
            AuditEntry(
                "platform.role.granted",
                "platform.role-grant",
                grantId,
                purpose = null,
                detail = mapOf("userId" to adminId.value, "role" to StandardRole.LAB_ADMIN.code),
            ),
        )
        return ProvisionedTenant(tenantId, siteId, adminId, adminSubject)
    }
}

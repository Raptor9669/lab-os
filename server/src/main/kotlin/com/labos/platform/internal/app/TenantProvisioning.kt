package com.labos.platform.internal.app

import com.labos.platform.Actor
import com.labos.platform.ActorContext
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.PreparedTenant
import com.labos.platform.ProvisionTenant
import com.labos.platform.ProvisionedTenant
import com.labos.platform.SiteId
import com.labos.platform.StandardRole
import com.labos.platform.TenantContext
import com.labos.platform.TenantId
import com.labos.platform.TenantSlugTaken
import com.labos.platform.TenantStatus
import com.labos.platform.TenantSummary
import com.labos.platform.Tenants
import com.labos.platform.UserId
import com.labos.platform.atUtc
import com.labos.platform.internal.db.AppUserRepository
import com.labos.platform.internal.db.RoleGrantRepository
import com.labos.platform.internal.db.SiteRepository
import com.labos.platform.internal.db.TenantRepository
import com.labos.platform.internal.db.jooq.tables.records.TenantRecord
import com.labos.platform.nowMicros
import org.springframework.dao.DuplicateKeyException
import org.springframework.stereotype.Service
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock

/**
 * Creates tenants and finds them (implementation guide §22.3). Our own team runs it, from the ops
 * console (ADR-035), and the demo-tenant loader and tests run it as the system; it is never
 * exposed to labs.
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
) : Tenants {
    /** Prepares and creates a lab in one go, as [actor]: for the demo-tenant loader and tests. */
    fun provision(
        command: ProvisionTenant,
        actor: Actor = Actor.SYSTEM,
    ): ProvisionedTenant {
        val prepared = prepare(command)
        return TenantContext.runAs(prepared.tenantId) {
            ActorContext.runAs(actor) { create(command, prepared) }
        }
    }

    override fun page(
        afterSlug: String?,
        limit: Int,
    ): List<TenantSummary> {
        require(limit > 0) { "A page holds at least one lab" }
        return tenants.page(afterSlug, limit).map { it.toSummary() }
    }

    override fun find(id: TenantId): TenantSummary? = tenants.findById(id)?.toSummary()

    override fun findBySlug(slug: String): TenantSummary? = tenants.findBySlug(slug)?.toSummary()

    override fun prepare(tenant: ProvisionTenant): PreparedTenant {
        if (tenants.existsBySlug(tenant.slug)) throw TenantSlugTaken()
        directory.ensureOrganization(tenant.slug, tenant.displayName)
        val adminSubject = tenant.firstAdmin.let { directory.ensurePerson(it.email, it.displayName) }
        directory.addMember(tenant.slug, adminSubject)
        return PreparedTenant(TenantId.new(), adminSubject)
    }

    override fun create(
        tenant: ProvisionTenant,
        prepared: PreparedTenant,
    ): ProvisionedTenant {
        check(TenantContext.currentOrNull() == prepared.tenantId) { "Create a tenant inside its own tenant context" }
        return requireNotNull(transactions.execute { record(tenant, prepared) })
    }

    private fun record(
        command: ProvisionTenant,
        prepared: PreparedTenant,
    ): ProvisionedTenant {
        // Another lab may have taken the slug since it was prepared; the unique index is the last word.
        if (tenants.existsBySlug(command.slug)) throw TenantSlugTaken()
        val now = clock.nowMicros().atUtc()
        val by = ActorContext.current().userId?.value
        val tenantId = prepared.tenantId
        try {
            tenants.insert(tenantId, command.slug, command.legalName, command.displayName, now)
        } catch (_: DuplicateKeyException) {
            throw TenantSlugTaken()
        }
        auditLog.record(AuditEntry("platform.tenant.provisioned", "platform.tenant", tenantId.value, purpose = null))

        val siteId = SiteId.new()
        command.firstSite.let { sites.insert(siteId, it.code, it.name, it.stateCode, it.pincode, now, by) }
        auditLog.record(AuditEntry("platform.site.created", "platform.site", siteId.value, purpose = null))

        val adminId = UserId.new()
        command.firstAdmin.let { users.insert(adminId, prepared.adminSubject, it.displayName, it.email, now, by) }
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
        return ProvisionedTenant(tenantId, siteId, adminId, prepared.adminSubject)
    }

    private fun TenantRecord.toSummary() =
        TenantSummary(
            id = TenantId(id),
            slug = slug,
            legalName = legalName,
            displayName = displayName,
            status = TenantStatus.fromCode(status),
            createdAt = createdAt.toInstant(),
        )
}

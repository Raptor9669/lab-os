package com.labos.platform.internal.app

import com.labos.platform.Actor
import com.labos.platform.ActorContext
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.ResourceNotFound
import com.labos.platform.TenantContext
import com.labos.platform.TenantId
import com.labos.platform.UserId
import com.labos.platform.internal.db.AppUserRepository
import com.labos.platform.internal.db.TenantRepository
import com.labos.platform.internal.db.TenantStatus
import com.labos.platform.internal.db.UserStatus
import com.labos.platform.nowMicros
import org.springframework.stereotype.Service
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock

/**
 * Signing staff in and choosing the lab they work for (implementation guide §8.1, §8.2).
 *
 * Keycloak authenticates the person and says which organizations they belong to; each
 * organization's alias is a tenant's slug. A person may work for several labs, such as a
 * consultant pathologist, but only where the tenant is active and they have an active account.
 * Starting work for a lab is recorded in that lab's audit trail.
 */
@Service
internal class StaffSessions(
    private val tenants: TenantRepository,
    private val users: AppUserRepository,
    private val auditLog: AuditLog,
    private val clock: Clock,
    transactionManager: PlatformTransactionManager,
) {
    private val transactions = TransactionTemplate(transactionManager)
    private val readOnly = TransactionTemplate(transactionManager).apply { isReadOnly = true }

    /**
     * The identity for a person Keycloak has just signed in, with their only lab already chosen.
     * Null when they have no active account in any lab, so sign-in is refused.
     */
    fun signIn(
        subject: String,
        organizations: Collection<String>,
    ): StaffIdentity? {
        val memberships = membershipsOf(subject, organizations)
        if (memberships.isEmpty()) return null
        val identity = StaffIdentity(subject, memberships, current = null, signedInAt = clock.nowMicros())
        return memberships.singleOrNull()?.let { selectTenant(identity, it.tenantId) } ?: identity
    }

    /**
     * Starts working for [tenantId]. A lab the person doesn't work for is reported as not found,
     * so its existence never leaks. Call it with no tenant set: code never switches tenants.
     */
    fun selectTenant(
        identity: StaffIdentity,
        tenantId: TenantId,
    ): StaffIdentity {
        val membership = identity.membershipIn(tenantId) ?: throw ResourceNotFound("platform.tenant")
        TenantContext.runAs(tenantId) {
            ActorContext.runAs(Actor.user(membership.userId)) {
                transactions.executeWithoutResult {
                    auditLog.record(AuditEntry("platform.session.started", "platform.user", membership.userId.value, purpose = null))
                }
            }
        }
        return identity.copy(current = membership)
    }

    private fun membershipsOf(
        subject: String,
        organizations: Collection<String>,
    ): List<TenantMembership> =
        tenants
            .findBySlugs(organizations)
            .filter { TenantStatus.fromCode(it.status) == TenantStatus.ACTIVE }
            .mapNotNull { tenant ->
                val tenantId = TenantId(tenant.id)
                val user = TenantContext.runAs(tenantId) { readOnly.execute { users.findBySubject(subject) } }
                user
                    ?.takeIf { it.status == UserStatus.ACTIVE.code }
                    ?.let { TenantMembership(tenantId, tenant.displayName, UserId(it.id), it.displayName) }
            }
}

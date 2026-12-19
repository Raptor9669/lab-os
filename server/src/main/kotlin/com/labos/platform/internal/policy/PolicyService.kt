package com.labos.platform.internal.policy

import com.labos.platform.Actor
import com.labos.platform.ActorContext
import com.labos.platform.ActorType
import com.labos.platform.PermissionDefinition
import com.labos.platform.PermissionDenied
import com.labos.platform.PermissionSet
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.SiteId
import com.labos.platform.StandardRole
import com.labos.platform.TenantContext
import com.labos.platform.internal.db.ActiveGrant
import com.labos.platform.internal.db.RoleGrantRepository
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate

/**
 * The policy layer (implementation guide §8.4). Permissions come from every module's
 * [PermissionSet]; roles come from the actor's active role grants, read fresh for each check, so a
 * revoked grant or a deactivated user loses access at once.
 *
 * - The system (jobs and listeners) may do anything a use case allows.
 * - A user needs a grant of a role that holds the permission, for the site or for every site, and
 *   the purpose must be one the permission allows.
 * - A patient, acting through a link the lab gave them, holds only the permissions marked for
 *   patients (ADR-031). The link fixes whose record they act on.
 * - An operator, one of our team in the ops console, holds only the permissions marked for
 *   operators (ADR-035), in every lab.
 * - Support, one of our team inside a support session the lab admin approved, holds only the
 *   permissions marked for support (ADR-089), at every site, while the session is active: the
 *   staff web's filter checks the session before each request.
 * - Device actors are refused until device permissions exist.
 */
@Service
internal class PolicyService(
    permissionSets: List<PermissionSet>,
    private val grants: RoleGrantRepository,
    transactionManager: PlatformTransactionManager,
) : Policy {
    private val definitions: Map<String, PermissionDefinition> = index(permissionSets)
    private val readOnly = TransactionTemplate(transactionManager).apply { isReadOnly = true }

    override fun require(
        permission: String,
        purpose: Purpose,
        site: SiteId?,
    ) {
        val definition = definitionOf(permission)
        if (purpose !in definition.purposes || !holds(definition, site)) {
            log.info("Denied {} for {} to {}", permission, purpose.code, ActorContext.currentOrNull()?.id)
            throw PermissionDenied(permission)
        }
    }

    override fun allows(
        permission: String,
        site: SiteId?,
    ): Boolean = holds(definitionOf(permission), site)

    override fun roles(site: SiteId?): Set<StandardRole> {
        val actor = ActorContext.currentOrNull()?.takeIf { it.type == ActorType.USER } ?: return emptySet()
        return grantsOf(actor).filter { it.covers(site) }.mapTo(HashSet()) { it.role }
    }

    /**
     * Every permission the current actor holds, at one site or more: what the staff web, or for an
     * operator the ops console, offers them.
     */
    fun permissionsOfCurrentActor(): Set<String> {
        val actor = ActorContext.currentOrNull() ?: return emptySet()
        val roles = if (actor.type == ActorType.USER) grantsOf(actor).mapTo(HashSet()) { it.role } else emptySet()
        return definitions.values
            .filter { definition ->
                when (actor.type) {
                    ActorType.OPERATOR -> definition.operators
                    ActorType.SUPPORT -> definition.support
                    else -> definition.roles.any(roles::contains)
                }
            }.mapTo(sortedSetOf()) { it.name }
    }

    fun definition(permission: String): PermissionDefinition? = definitions[permission]

    private fun holds(
        definition: PermissionDefinition,
        site: SiteId?,
    ): Boolean {
        val actor = ActorContext.currentOrNull() ?: return false
        return when (actor.type) {
            ActorType.SYSTEM -> true
            ActorType.USER -> grantsOf(actor).any { it.role in definition.roles && it.covers(site) }
            ActorType.PATIENT -> definition.patients
            ActorType.OPERATOR -> definition.operators
            ActorType.SUPPORT -> definition.support && actor.support != null
            ActorType.DEVICE -> false
        }
    }

    private fun grantsOf(actor: Actor): List<ActiveGrant> {
        val userId = actor.userId ?: return emptyList()
        if (TenantContext.currentOrNull() == null) return emptyList()
        return readOnly.execute { grants.activeGrantsOf(userId) }.orEmpty()
    }

    /** A grant for every site covers any site; a grant for one site covers that site. */
    private fun ActiveGrant.covers(site: SiteId?): Boolean = site == null || siteId == null || siteId == site

    private fun definitionOf(permission: String): PermissionDefinition =
        requireNotNull(definitions[permission]) { "No module defines the permission $permission" }

    private companion object {
        val log = LoggerFactory.getLogger(PolicyService::class.java)

        fun index(permissionSets: List<PermissionSet>): Map<String, PermissionDefinition> {
            val all = permissionSets.flatMap { it.permissions }
            val duplicates = all.groupBy { it.name }.filterValues { it.size > 1 }.keys
            check(duplicates.isEmpty()) { "Permissions defined more than once: $duplicates" }
            return all.associateBy { it.name }
        }
    }
}

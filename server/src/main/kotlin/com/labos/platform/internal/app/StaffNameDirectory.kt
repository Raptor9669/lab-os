package com.labos.platform.internal.app

import com.labos.platform.SiteId
import com.labos.platform.StaffNames
import com.labos.platform.UserId
import com.labos.platform.internal.db.AppUserRepository
import com.labos.platform.internal.db.RoleGrantRepository
import com.labos.platform.internal.policy.PolicyService
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** Answers other modules with the names of the current lab's staff. */
@Service
internal class StaffNameDirectory(
    private val users: AppUserRepository,
    private val grants: RoleGrantRepository,
    private val policy: PolicyService,
) : StaffNames {
    @Transactional(readOnly = true)
    override fun of(users: Collection<UserId>): Map<UserId, String> = this.users.displayNames(users.toSet())

    @Transactional(readOnly = true)
    override fun holding(
        permission: String,
        site: SiteId,
    ): Map<UserId, String> {
        val roles = requireNotNull(policy.definition(permission)) { "No module defines the permission $permission" }.roles
        return users
            .displayNames(grants.activeHoldersOf(roles, site).toSet())
            .entries
            .sortedWith(compareBy({ it.value }, { it.key.value }))
            .associate { it.toPair() }
    }
}

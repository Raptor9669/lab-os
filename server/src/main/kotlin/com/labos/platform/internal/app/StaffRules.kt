package com.labos.platform.internal.app

import com.labos.platform.Entitlements
import com.labos.platform.SiteId
import com.labos.platform.StandardRole
import com.labos.platform.internal.PlatformLimits
import com.labos.platform.internal.db.ActiveGrant
import com.labos.platform.internal.db.AppUserRepository
import com.labos.platform.internal.db.SiteRepository
import org.springframework.stereotype.Component

/**
 * What every change to the lab's staff must keep true (implementation guide §8.4, §22.3). Each
 * check reads the current tenant's data, so it runs inside the change's transaction.
 */
@Component
internal class StaffRules(
    private val sites: SiteRepository,
    private val users: AppUserRepository,
    private val entitlements: Entitlements,
) {
    /**
     * Refuses roles that can't be held together, or that name a site the lab doesn't have open.
     * Only the roles in [adding] need an open site: one already held may stay on a closed site.
     */
    fun checkRoles(
        roles: Set<ActiveGrant>,
        adding: Set<ActiveGrant> = roles,
    ) {
        // Whoever manages staff manages them for the whole lab, so the lab admin role is never for one site.
        if (roles.any { it.role == StandardRole.LAB_ADMIN && it.siteId != null }) throw LabAdminForOneSite()
        val forEverySite = roles.filter { it.siteId == null }.mapTo(HashSet()) { it.role }
        if (roles.any { it.siteId != null && it.role in forEverySite }) throw OverlappingGrants()
        val sitesNeeded = adding.mapNotNullTo(HashSet()) { it.siteId }
        if (sitesNeeded.isNotEmpty()) {
            val open = sites.findAll().filter { it.status == OPEN_SITE }.mapTo(HashSet()) { SiteId(it.id) }
            if (!open.containsAll(sitesNeeded)) throw UnknownSite()
        }
    }

    /** Refuses one more active account than the lab's plan allows (plan §5.2). */
    fun requireRoomForOneMore() {
        entitlements.requireRoom(PlatformLimits.USERS, inUse = users.countActive())
    }

    /** Refuses a change that leaves no active lab admin, since nobody could manage the staff then. */
    fun requireLabAdmin() {
        if (users.countActiveHolding(StandardRole.LAB_ADMIN) == 0) throw LastLabAdmin()
    }

    private companion object {
        const val OPEN_SITE = "active"
    }
}

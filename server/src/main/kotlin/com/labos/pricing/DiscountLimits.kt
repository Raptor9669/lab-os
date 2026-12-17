package com.labos.pricing

import com.labos.platform.SiteId

/**
 * Each billing role's discount limit, for the module that discounts visits (ADR-053). It checks no
 * permission: the use case calling it has checked its own.
 */
interface DiscountLimits {
    /**
     * The most the current user may discount a visit at [site] on their own, as a percent of its
     * total from 0 to 100: the highest limit of the roles they hold there, and 0 when they hold none
     * that bills.
     */
    fun ofCurrentUser(site: SiteId): Int
}

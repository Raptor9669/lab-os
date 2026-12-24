package com.labos.platform

/** One of the current lab's sites, as other modules see it. */
data class SiteDetails(
    val id: SiteId,
    /** Starts the site's visit numbers (guide §6.4), such as `GGN1`, and its bill numbers when it fits (ADR-040). */
    val code: String,
    val name: String,
    /** Whether the site is open; a closed one takes no new work. */
    val open: Boolean,
    /** Its postal address as documents print it, in lines, or null until the lab admin sets it. */
    val address: String?,
    /** Its registration number under the law its rule-pack names ([RulePacks]), or null. */
    val registrationNumber: String?,
    /** Its GST registration, which its bills name, or null. */
    val gstin: String? = null,
)

/**
 * The current lab's sites, for the modules that number and place work at them. It checks no
 * permission of its own: the use case calling it has checked its own.
 */
interface Sites {
    /** [site], or null when the lab has no such site. */
    fun find(site: SiteId): SiteDetails?

    /** Every site of the lab, open or closed, in code order. */
    fun all(): List<SiteDetails>
}

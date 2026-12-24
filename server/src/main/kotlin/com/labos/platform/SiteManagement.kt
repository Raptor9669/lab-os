package com.labos.platform

/** One of a lab's sites, as our own team manages it (ADR-146). */
data class ManagedSite(
    val id: SiteId,
    val code: String,
    val name: String,
    val stateCode: String,
    val pincode: String,
    val open: Boolean,
    /** The rule-pack its state gives it (ADR-045). */
    val rules: String,
    val version: Int,
)

/** What our own team may change of a site. Its code never changes: it starts the site's visit and bill numbers. */
data class SiteChange(
    val name: String,
    val stateCode: String,
    val pincode: String,
    val open: Boolean,
)

/**
 * The current lab's sites, for our own team's use cases (REQ-PLAT-031, ADR-146): labs change only the
 * details their documents print. It checks no permission of its own: the use case calling it has. Each
 * call joins the current transaction, and audits what it changes under the current actor.
 */
interface SiteManagement {
    /** Every site of the lab, open or closed, in code order. */
    fun all(): List<ManagedSite>

    /** Opens a new site. [SiteCodeTaken] when the lab has one with its code, open or closed. */
    fun add(site: NewSite): ManagedSite

    /**
     * Changes [site], at [expectedVersion]. Another state gives the site that state's rule-pack, and
     * clears its registration number and GSTIN, which the old state gave it. A closed site takes no new
     * visit, and what is under way there is finished as before; it can be opened again. The lab always
     * keeps one open: [LastOpenSite].
     */
    fun change(
        site: SiteId,
        change: SiteChange,
        expectedVersion: Int,
    ): ManagedSite
}

/** Another of the lab's sites has this code, open or closed (409): its numbers must stay its own. */
class SiteCodeTaken : StateConflict("PLATFORM_SITE_CODE_TAKEN", "Another of the lab's sites has this code")

/** The lab's only open site stays open (422). */
class LastOpenSite : BusinessRuleViolation("PLATFORM_LAST_OPEN_SITE", "The lab needs at least one open site")

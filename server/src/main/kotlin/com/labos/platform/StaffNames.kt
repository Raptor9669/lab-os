package com.labos.platform

/**
 * The names other modules show for the current lab's staff, such as the pathologist who approved
 * a record. It checks no permission of its own: a staff member's name is no secret among the
 * lab's staff, and the use case that shows it has checked its own.
 */
interface StaffNames {
    /** The display name of each of [users]; a user the lab has no account for is left out. */
    fun of(users: Collection<UserId>): Map<UserId, String>

    /**
     * The display names of the active staff who hold [permission] at [site], by a grant for it or
     * for every site, in the order of their names: those a screen offers to name as who did something.
     */
    fun holding(
        permission: String,
        site: SiteId,
    ): Map<UserId, String>
}

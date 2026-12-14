package com.labos.platform

/**
 * The names other modules show for the current lab's staff, such as the pathologist who approved
 * a record. It checks no permission of its own: a staff member's name is no secret among the
 * lab's staff, and the use case that shows it has checked its own.
 */
interface StaffNames {
    /** The display name of each of [users]; a user the lab has no account for is left out. */
    fun of(users: Collection<UserId>): Map<UserId, String>
}

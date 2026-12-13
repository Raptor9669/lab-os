package com.labos.platform.internal.app

import com.labos.platform.TenantId
import com.labos.platform.UserId
import java.io.Serializable
import java.time.Instant

/** A lab the staff member works for, and their account there. */
internal data class TenantMembership(
    val tenantId: TenantId,
    val tenantName: String,
    val userId: UserId,
    val displayName: String,
) : Serializable {
    private companion object {
        private const val serialVersionUID = 1L
    }
}

/**
 * Who is signed in, and for which lab, as the server-side session keeps it (implementation guide
 * §8.2).
 *
 * The session store serializes it. Changing its fields makes stored sessions unreadable, so bump
 * `serialVersionUID` with the change and everyone signs in again after the release.
 */
internal data class StaffIdentity(
    /** The Keycloak user ID. */
    val subject: String,
    /** The labs the person has an active account with, among the organizations they belong to. */
    val memberships: List<TenantMembership>,
    /** The lab the session works for; null until one is chosen. */
    val current: TenantMembership?,
    val signedInAt: Instant,
) : Serializable {
    init {
        require(memberships.isNotEmpty()) { "A staff identity needs at least one lab" }
        require(current == null || current in memberships) { "The current lab must be one of the memberships" }
    }

    /** The name to greet the person by: their name in the current lab, or in their first lab. */
    val displayName: String get() = (current ?: memberships.first()).displayName

    fun membershipIn(tenantId: TenantId): TenantMembership? = memberships.firstOrNull { it.tenantId == tenantId }

    private companion object {
        private const val serialVersionUID = 1L
    }
}

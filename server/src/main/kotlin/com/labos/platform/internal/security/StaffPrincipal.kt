package com.labos.platform.internal.security

import com.labos.platform.internal.app.StaffIdentity
import org.springframework.security.oauth2.core.oidc.user.OidcUser
import java.io.Serializable

/** An authenticated principal that is a lab's staff member. Later sign-in methods, such as a shift PIN (guide §8.3), add their own. */
internal interface StaffPrincipal {
    val staff: StaffIdentity
}

/**
 * A staff member signed in through Keycloak. It stays an [OidcUser], so signing out can end the
 * Keycloak session too.
 */
internal class StaffOidcUser(
    val oidcUser: OidcUser,
    override val staff: StaffIdentity,
) : OidcUser by oidcUser,
    StaffPrincipal,
    Serializable {
    fun withStaff(staff: StaffIdentity): StaffOidcUser = StaffOidcUser(oidcUser, staff)

    private companion object {
        private const val serialVersionUID = 1L
    }
}

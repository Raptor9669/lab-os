package com.labos.platform.internal.security

import com.labos.platform.internal.app.StaffSessions
import org.springframework.security.oauth2.client.oidc.userinfo.OidcUserRequest
import org.springframework.security.oauth2.client.oidc.userinfo.OidcUserService
import org.springframework.security.oauth2.client.userinfo.OAuth2UserService
import org.springframework.security.oauth2.core.OAuth2AuthenticationException
import org.springframework.security.oauth2.core.OAuth2Error
import org.springframework.security.oauth2.core.OAuth2ErrorCodes
import org.springframework.security.oauth2.core.oidc.user.OidcUser
import org.springframework.stereotype.Component

/**
 * Turns a Keycloak sign-in into a staff session (implementation guide §8.1). Tokens carry the
 * person and their organizations, never their permissions: those come from the policy layer.
 */
@Component
internal class StaffOidcUserService(
    private val sessions: StaffSessions,
) : OAuth2UserService<OidcUserRequest, OidcUser> {
    private val delegate = OidcUserService()

    override fun loadUser(userRequest: OidcUserRequest): OidcUser {
        val user = delegate.loadUser(userRequest)
        val subject = checkNotNull(user.subject) { "Keycloak's ID token has no subject" }
        val staff =
            sessions.signIn(subject, organizationsOf(user))
                ?: throw OAuth2AuthenticationException(OAuth2Error(OAuth2ErrorCodes.ACCESS_DENIED, "No active staff account", null))
        return StaffOidcUser(user, staff)
    }

    companion object {
        /** Keycloak's organization claim. */
        const val ORGANIZATION_CLAIM = "organization"

        /**
         * The aliases of the person's organizations. Keycloak sends a list of aliases, or a map keyed
         * by alias when organization attributes are added to the token.
         */
        fun organizationsOf(user: OidcUser): Set<String> =
            when (val claim = user.claims[ORGANIZATION_CLAIM]) {
                is Collection<*> -> claim.filterIsInstance<String>().toSet()
                is Map<*, *> -> claim.keys.filterIsInstance<String>().toSet()
                is String -> setOf(claim)
                else -> emptySet()
            }
    }
}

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
        requireSecondFactor(user)
        val subject = checkNotNull(user.subject) { "Keycloak's ID token has no subject" }
        val staff =
            sessions.signIn(subject, organizationsOf(user))
                ?: throw OAuth2AuthenticationException(OAuth2Error(OAuth2ErrorCodes.ACCESS_DENIED, "No active staff account", null))
        return StaffOidcUser(user, staff)
    }

    companion object {
        /** Keycloak's organization claim. */
        const val ORGANIZATION_CLAIM = "organization"

        /** How the person signed in, as RFC 8176 method names, from the realm's flow (infra/keycloak/). */
        const val AMR_CLAIM = "amr"

        /** The error a sign-in without a second factor fails with; the staff web explains it. */
        const val SECOND_FACTOR_REQUIRED = "second_factor_required"

        /**
         * The RFC 8176 methods that count as a second factor: a one-time code, a hardware or
         * software key such as a passkey, or several factors at once.
         */
        val SECOND_FACTORS = setOf("otp", "hwk", "swk", "mfa")

        /**
         * Refuses a sign-in that Keycloak didn't complete with a second factor. MFA is required for
         * all staff (guide §8.1), so this holds even if the realm's flow were changed by mistake.
         * Keycloak also leaves the factor out when someone sets up an authenticator during the
         * sign-in, so that first sign-in is refused too, and the next one, with a code, succeeds.
         */
        fun requireSecondFactor(user: OidcUser) {
            if (authenticationMethodsOf(user).none { it in SECOND_FACTORS }) {
                throw OAuth2AuthenticationException(OAuth2Error(SECOND_FACTOR_REQUIRED, "Sign in again with a second factor", null))
            }
        }

        fun authenticationMethodsOf(user: OidcUser): Set<String> =
            when (val claim = user.claims[AMR_CLAIM]) {
                is Collection<*> -> claim.filterIsInstance<String>().toSet()
                is String -> setOf(claim)
                else -> emptySet()
            }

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

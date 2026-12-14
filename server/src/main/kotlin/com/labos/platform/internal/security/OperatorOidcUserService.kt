package com.labos.platform.internal.security

import com.labos.platform.nowMicros
import org.springframework.security.oauth2.client.oidc.userinfo.OidcUserRequest
import org.springframework.security.oauth2.client.oidc.userinfo.OidcUserService
import org.springframework.security.oauth2.client.userinfo.OAuth2UserService
import org.springframework.security.oauth2.core.OAuth2AuthenticationException
import org.springframework.security.oauth2.core.OAuth2Error
import org.springframework.security.oauth2.core.OAuth2ErrorCodes
import org.springframework.security.oauth2.core.oidc.user.OidcUser
import java.time.Clock
import java.util.UUID

/**
 * Turns a sign-in through the ops realm into an operator's session (ADR-035). Everyone with an
 * account in the ops realm is one of our team, and must have signed in with a second factor, as
 * staff must.
 */
internal class OperatorOidcUserService(
    private val clock: Clock,
) : OAuth2UserService<OidcUserRequest, OidcUser> {
    private val delegate = OidcUserService()

    override fun loadUser(userRequest: OidcUserRequest): OidcUser {
        val user = delegate.loadUser(userRequest)
        StaffOidcUserService.requireSecondFactor(user)
        val operatorId = user.subject?.let(::uuidOrNull) ?: throw refused("The ops realm's ID token has no account ID")
        val displayName = user.fullName?.takeIf { it.isNotBlank() } ?: user.email ?: throw refused("The operator has no name")
        return OperatorOidcUser(user, OperatorIdentity(operatorId, displayName, clock.nowMicros()))
    }

    private fun uuidOrNull(subject: String): UUID? = runCatching { UUID.fromString(subject) }.getOrNull()

    private fun refused(reason: String) = OAuth2AuthenticationException(OAuth2Error(OAuth2ErrorCodes.ACCESS_DENIED, reason, null))
}

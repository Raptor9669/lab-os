package com.labos.test

import com.labos.platform.internal.app.StaffIdentity
import com.labos.platform.internal.app.StaffSessions
import com.labos.platform.internal.security.StaffOidcUser
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken
import org.springframework.security.oauth2.core.oidc.OidcIdToken
import org.springframework.security.oauth2.core.oidc.user.DefaultOidcUser
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication
import org.springframework.stereotype.Component
import org.springframework.test.web.servlet.request.RequestPostProcessor
import java.time.Instant

/**
 * Signs staff in for tests the way a Keycloak sign-in does, through [StaffSessions], without
 * Keycloak itself.
 */
@Component
class TestSignIn internal constructor(
    private val sessions: StaffSessions,
) {
    /** The session identity of [subject], a member of the [organizations] (tenant slugs). */
    internal fun identity(
        subject: String,
        vararg organizations: String,
    ): StaffIdentity = checkNotNull(sessions.signIn(subject, organizations.toList())) { "$subject has no active account in $organizations" }

    /** A request signed in as the tenant's lab admin. */
    fun asAdmin(tenant: TestTenant): RequestPostProcessor = signedIn(identity(tenant.adminSubject, tenant.slug))

    /** A request signed in as [staff] of [tenant]. */
    fun asStaff(
        tenant: TestTenant,
        staff: TestStaffMember,
    ): RequestPostProcessor = signedIn(identity(staff.subject, tenant.slug))

    internal fun signedIn(staff: StaffIdentity): RequestPostProcessor {
        val idToken = OidcIdToken("test-token", ISSUED_AT, ISSUED_AT.plusSeconds(TOKEN_LIFETIME_SECONDS), mapOf("sub" to staff.subject))
        val principal = StaffOidcUser(DefaultOidcUser(emptyList(), idToken), staff)
        return authentication(OAuth2AuthenticationToken(principal, emptyList(), "staff"))
    }

    private companion object {
        val ISSUED_AT: Instant = Instant.parse("2026-01-01T00:00:00Z")
        const val TOKEN_LIFETIME_SECONDS = 3_600L
    }
}

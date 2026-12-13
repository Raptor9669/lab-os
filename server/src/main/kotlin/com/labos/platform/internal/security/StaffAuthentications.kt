package com.labos.platform.internal.security

import com.labos.platform.internal.app.StaffIdentity
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken
import org.springframework.security.web.context.SecurityContextRepository
import org.springframework.stereotype.Component
import org.springframework.web.context.request.RequestContextHolder
import org.springframework.web.context.request.ServletRequestAttributes

/** Reads and replaces the signed-in staff member of the current request. */
@Component
internal class StaffAuthentications(
    private val securityContexts: SecurityContextRepository,
) {
    /** The signed-in staff member. Endpoints under /api require a signed-in session, so one is there. */
    fun current(): StaffIdentity =
        checkNotNull((SecurityContextHolder.getContext().authentication?.principal as? StaffPrincipal)?.staff) {
            "No staff member is signed in"
        }

    /**
     * Stores [staff] in the session in place of the current identity, under a new session ID, as
     * any change of privilege requires.
     */
    fun replace(staff: StaffIdentity) {
        val authentication = SecurityContextHolder.getContext().authentication as? OAuth2AuthenticationToken
        val principal = authentication?.principal as? StaffOidcUser
        checkNotNull(principal) { "Only a Keycloak sign-in can change labs" }
        val context = SecurityContextHolder.createEmptyContext()
        context.authentication =
            OAuth2AuthenticationToken(principal.withStaff(staff), authentication.authorities, authentication.authorizedClientRegistrationId)
        SecurityContextHolder.setContext(context)

        val attributes = RequestContextHolder.currentRequestAttributes() as ServletRequestAttributes
        val request = attributes.request
        request.getSession(false)?.let { request.changeSessionId() }
        securityContexts.saveContext(context, request, checkNotNull(attributes.response) { "No response to save the session to" })
    }
}

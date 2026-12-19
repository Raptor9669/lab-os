package com.labos.platform.internal.security

import com.labos.platform.NotInSupportSession
import com.labos.platform.internal.app.StaffIdentity
import com.labos.platform.internal.app.UnlockedShift
import org.springframework.security.core.Authentication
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
    /**
     * The signed-in staff member. Endpoints under /api require a signed-in session, so one is there;
     * in a support session there is none, and what needs a staff member is refused.
     */
    fun current(): StaffIdentity {
        val principal = SecurityContextHolder.getContext().authentication?.principal
        if (principal is SupportPrincipal) throw NotInSupportSession()
        return checkNotNull((principal as? StaffPrincipal)?.staff) { "No staff member is signed in" }
    }

    /** The support session the browser is signed in by, if it is one (ADR-089). */
    fun support(): SupportPrincipal? = SecurityContextHolder.getContext().authentication?.principal as? SupportPrincipal

    /** Whether the session comes from a full sign-in through Keycloak, rather than a shared PC's PIN (ADR-060). */
    fun isFullSignIn(): Boolean = SecurityContextHolder.getContext().authentication?.principal is StaffOidcUser

    /**
     * Stores [staff] in the session in place of the current identity, under a new session ID, as
     * any change of privilege requires.
     */
    fun replace(staff: StaffIdentity) {
        val authentication = SecurityContextHolder.getContext().authentication
        val replaced =
            when (val principal = authentication?.principal) {
                is StaffOidcUser -> {
                    val signIn = authentication as OAuth2AuthenticationToken
                    OAuth2AuthenticationToken(principal.withStaff(staff), signIn.authorities, signIn.authorizedClientRegistrationId)
                }

                is StaffShiftUser -> {
                    ShiftAuthentication(principal.withStaff(staff))
                }

                else -> {
                    error("No staff member is signed in")
                }
            }
        save(replaced, newSession = false)
    }

    /**
     * Starts a session for the person [unlocked] names, after their PIN on a shared PC (ADR-060).
     * Any session the browser had ends first, so the new one has an ID of its own.
     */
    fun startShiftSession(unlocked: UnlockedShift) {
        save(ShiftAuthentication(StaffShiftUser(unlocked.identity, unlocked.shiftId, unlocked.deviceId)), newSession = true)
    }

    /**
     * Starts a session for one of our team inside a lab by a support session's entry link (ADR-089).
     * Any session the browser had ends first, so the new one has an ID of its own.
     */
    fun startSupportSession(principal: SupportPrincipal) {
        save(SupportAuthentication(principal), newSession = true)
    }

    private fun save(
        authentication: Authentication,
        newSession: Boolean,
    ) {
        val context = SecurityContextHolder.createEmptyContext()
        context.authentication = authentication
        SecurityContextHolder.setContext(context)

        val attributes = RequestContextHolder.currentRequestAttributes() as ServletRequestAttributes
        val request = attributes.request
        val session = request.getSession(false)
        if (newSession) session?.invalidate() else session?.let { request.changeSessionId() }
        securityContexts.saveContext(context, request, checkNotNull(attributes.response) { "No response to save the session to" })
    }
}

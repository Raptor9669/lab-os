package com.labos.platform.internal.security

import com.labos.platform.Actor
import com.labos.platform.ActorContext
import com.labos.platform.SupportAccess
import com.labos.platform.TenantContext
import com.labos.platform.internal.app.StaffIdentity
import com.labos.platform.internal.app.TenantMembership
import com.labos.platform.internal.web.ProblemDetails
import com.labos.platform.internal.web.ProblemResponseWriter
import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.slf4j.MDC
import org.springframework.http.HttpMethod
import org.springframework.http.HttpStatus
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.web.filter.OncePerRequestFilter
import java.time.Clock
import java.time.Duration

/**
 * Runs each signed-in staff member's request for the lab they chose (implementation guide §5.6,
 * §6.3): the rest of the request runs inside [TenantContext.runAs] and [ActorContext.runAs], so
 * every transaction it starts carries the tenant, and every audit event the actor.
 *
 * It also ends sessions older than the maximum lifetime, however active (guide §8.2). Choosing a
 * lab runs without a tenant, because code running for one tenant never switches to another.
 *
 * One of our team in a support session (ADR-089) runs as the support actor in the session's lab,
 * after the session is checked in the database: one ended, or past its time, signs the browser out.
 */
internal class StaffContextFilter(
    private val clock: Clock,
    private val maxSessionLifetime: Duration,
    private val problems: ProblemResponseWriter,
    private val supportAccess: SupportAccess,
) : OncePerRequestFilter() {
    override fun doFilterInternal(
        request: HttpServletRequest,
        response: HttpServletResponse,
        chain: FilterChain,
    ) {
        val principal = SecurityContextHolder.getContext().authentication?.principal
        if (principal is SupportPrincipal) return runForSupport(principal, request, response, chain)
        val staff = (principal as? StaffPrincipal)?.staff
        val current = staff?.current
        when {
            staff == null -> chain.doFilter(request, response)
            hasExpired(staff) -> endSession(request, response, chain)
            current == null || isTenantSelection(request) -> chain.doFilter(request, response)
            else -> runFor(current, request, response, chain)
        }
    }

    private fun runFor(
        membership: TenantMembership,
        request: HttpServletRequest,
        response: HttpServletResponse,
        chain: FilterChain,
    ) {
        MDC.putCloseable(MDC_TENANT, membership.tenantId.toString()).use {
            MDC.putCloseable(MDC_USER, membership.userId.toString()).use {
                TenantContext.runAs(membership.tenantId) {
                    ActorContext.runAs(Actor.user(membership.userId)) { chain.doFilter(request, response) }
                }
            }
        }
    }

    private fun runForSupport(
        principal: SupportPrincipal,
        request: HttpServletRequest,
        response: HttpServletResponse,
        chain: FilterChain,
    ) {
        val tenant = principal.tenantId
        val grant =
            TenantContext.runAs(tenant) { supportAccess.active(principal.grant.sessionId) }?.takeIf {
                it.operatorId == principal.grant.operatorId
            }
        if (grant == null) return endSession(request, response, chain)
        MDC.putCloseable(MDC_TENANT, tenant.toString()).use {
            MDC.putCloseable(MDC_OPERATOR, grant.operatorId.toString()).use {
                TenantContext.runAs(tenant) {
                    ActorContext.runAs(Actor.support(grant)) { chain.doFilter(request, response) }
                }
            }
        }
    }

    private fun hasExpired(staff: StaffIdentity): Boolean = staff.signedInAt.plus(maxSessionLifetime).isBefore(clock.instant())

    /**
     * Signs the browser out. An API request is refused, so the app knows; anything else, such as
     * loading the app itself, goes on signed out, so the app can say what happened.
     */
    private fun endSession(
        request: HttpServletRequest,
        response: HttpServletResponse,
        chain: FilterChain,
    ) {
        request.getSession(false)?.invalidate()
        SecurityContextHolder.clearContext()
        if (!request.requestURI.startsWith(request.contextPath + API_PREFIX)) return chain.doFilter(request, response)
        problems.write(
            request,
            response,
            ProblemDetails.of(HttpStatus.UNAUTHORIZED, "PLATFORM_SESSION_EXPIRED", "The session has ended; sign in again"),
        )
    }

    private fun isTenantSelection(request: HttpServletRequest): Boolean =
        request.method == HttpMethod.PUT.name() && request.requestURI == request.contextPath + TENANT_SELECTION_PATH

    companion object {
        const val TENANT_SELECTION_PATH = "/api/v1/platform/session/tenant"
        private const val API_PREFIX = "/api/"
        private const val MDC_TENANT = "tenantId"
        private const val MDC_USER = "userId"
        private const val MDC_OPERATOR = "operatorId"
    }
}

package com.labos.platform.internal.security

import com.labos.platform.TenantContext
import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.slf4j.MDC
import org.springframework.web.filter.OncePerRequestFilter

/**
 * Runs a shared PC's own requests that come with no session, for the lab its cookie names
 * (ADR-060), the way [PatientLinkFilter] runs a patient link's. With a session, the request runs
 * for the session's lab, and a cookie of another lab's opens nothing.
 */
internal class SharedDeviceFilter : OncePerRequestFilter() {
    override fun shouldNotFilter(request: HttpServletRequest): Boolean =
        !request.requestURI.removePrefix(request.contextPath).startsWith(SharedDeviceCookies.PATH)

    override fun doFilterInternal(
        request: HttpServletRequest,
        response: HttpServletResponse,
        chain: FilterChain,
    ) {
        val token = SharedDeviceCookies.tokenOf(request)
        if (token == null || TenantContext.currentOrNull() != null) {
            chain.doFilter(request, response)
            return
        }
        MDC.putCloseable(MDC_TENANT, token.tenantId.toString()).use {
            TenantContext.runAs(token.tenantId) { chain.doFilter(request, response) }
        }
    }

    private companion object {
        const val MDC_TENANT = "tenantId"
    }
}

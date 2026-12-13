package com.labos.platform.internal.web

import com.labos.platform.Ids
import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.slf4j.MDC
import org.springframework.web.filter.OncePerRequestFilter

/**
 * Gives every request an ID (implementation guide §7.2): the caller's `X-Request-Id` when it is a
 * safe token, otherwise a new UUIDv7. The response carries it, problems quote it, and every log
 * line of the request has it through the MDC.
 */
internal class RequestIdFilter : OncePerRequestFilter() {
    override fun doFilterInternal(
        request: HttpServletRequest,
        response: HttpServletResponse,
        chain: FilterChain,
    ) {
        val requestId = request.getHeader(HEADER)?.takeIf { SAFE_ID.matches(it) } ?: Ids.new().toString()
        response.setHeader(HEADER, requestId)
        MDC.putCloseable(MDC_KEY, requestId).use { chain.doFilter(request, response) }
    }

    companion object {
        const val HEADER = "X-Request-Id"
        const val MDC_KEY = "requestId"

        /** Long enough to be unique, and nothing that could forge a log line. */
        private val SAFE_ID = Regex("^[A-Za-z0-9._-]{8,64}$")

        fun current(): String? = MDC.get(MDC_KEY)
    }
}

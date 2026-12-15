package com.labos.connect.internal.channel

import com.labos.connect.protocol.Channel
import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.web.filter.OncePerRequestFilter

/**
 * Keeps the channel and everything else apart (REQ-CONN-002, ADR-042): the channel's port serves
 * only the channel and the load balancer's health check, and the channel isn't served on any
 * other port. That is also why the certificate header can be trusted on the channel's port alone.
 */
internal class ChannelPortFilter(
    private val connector: ChannelConnector,
) : OncePerRequestFilter() {
    override fun doFilterInternal(
        request: HttpServletRequest,
        response: HttpServletResponse,
        chain: FilterChain,
    ) {
        val path = request.requestURI.removePrefix(request.contextPath)
        val onChannelPort = connector.port()?.let { it == request.localPort } == true
        val allowed =
            if (onChannelPort) {
                path == Channel.PATH || path == HEALTH || path.startsWith("$HEALTH/")
            } else {
                path != Channel.PATH
            }
        if (allowed) {
            chain.doFilter(request, response)
        } else {
            response.status = HttpServletResponse.SC_NOT_FOUND
        }
    }

    private companion object {
        const val HEALTH = "/actuator/health"
    }
}

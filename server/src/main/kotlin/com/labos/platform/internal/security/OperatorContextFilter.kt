package com.labos.platform.internal.security

import com.labos.platform.Actor
import com.labos.platform.ActorContext
import com.labos.platform.internal.web.ProblemDetails
import com.labos.platform.internal.web.ProblemResponseWriter
import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.slf4j.MDC
import org.springframework.http.HttpStatus
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.web.filter.OncePerRequestFilter
import java.time.Clock
import java.time.Duration

/**
 * Runs each signed-in operator's request as them (ADR-035), so every audit event names them. It
 * sets no tenant: an operator's use case acts on each lab inside that lab's own tenant context.
 * It also ends sessions older than the maximum lifetime, however active.
 */
internal class OperatorContextFilter(
    private val clock: Clock,
    private val maxSessionLifetime: Duration,
    private val problems: ProblemResponseWriter,
) : OncePerRequestFilter() {
    override fun doFilterInternal(
        request: HttpServletRequest,
        response: HttpServletResponse,
        chain: FilterChain,
    ) {
        val operator = (SecurityContextHolder.getContext().authentication?.principal as? OperatorOidcUser)?.operator
        when {
            operator == null -> {
                chain.doFilter(request, response)
            }

            operator.signedInAt.plus(maxSessionLifetime).isBefore(clock.instant()) -> {
                request.getSession(false)?.invalidate()
                SecurityContextHolder.clearContext()
                problems.write(
                    request,
                    response,
                    ProblemDetails.of(HttpStatus.UNAUTHORIZED, "PLATFORM_SESSION_EXPIRED", "The session has ended; sign in again"),
                )
            }

            else -> {
                MDC.putCloseable(MDC_OPERATOR, operator.operatorId.toString()).use {
                    ActorContext.runAs(Actor.operator(operator.operatorId)) { chain.doFilter(request, response) }
                }
            }
        }
    }

    private companion object {
        const val MDC_OPERATOR = "operatorId"
    }
}

package com.labos.platform.internal.security

import com.labos.platform.Actor
import com.labos.platform.ActorContext
import com.labos.platform.TenantContext
import com.labos.platform.TenantReference
import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.slf4j.MDC
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.core.Ordered
import org.springframework.core.annotation.Order
import org.springframework.security.config.annotation.web.builders.HttpSecurity
import org.springframework.security.config.http.SessionCreationPolicy
import org.springframework.security.web.SecurityFilterChain
import org.springframework.security.web.access.intercept.AuthorizationFilter
import org.springframework.security.web.context.RequestAttributeSecurityContextRepository
import org.springframework.web.filter.OncePerRequestFilter

/**
 * Webhooks from outside services at `/webhooks/<kind>/<reference>` (ADR-062), in a filter chain of
 * their own: stateless, with no session, cookie or CSRF token, since the service signs each one
 * and the use case checks that signature. Each runs as the system for the lab its reference names;
 * one whose reference names no lab is refused.
 */
@Configuration(proxyBeanMethods = false)
internal class WebhooksSecurity {
    @Bean
    @Order(Ordered.HIGHEST_PRECEDENCE + 3)
    fun webhooksFilterChain(http: HttpSecurity): SecurityFilterChain {
        http
            .securityMatcher("/webhooks/**")
            .authorizeHttpRequests { it.anyRequest().permitAll() }
            .sessionManagement { it.sessionCreationPolicy(SessionCreationPolicy.STATELESS) }
            .securityContext { it.securityContextRepository(RequestAttributeSecurityContextRepository()) }
            .requestCache { it.disable() }
            .csrf { it.disable() }
            .addFilterAfter(WebhookTenantFilter(), AuthorizationFilter::class.java)
        return http.build()
    }
}

/** Runs a webhook for the lab its reference names, as the system; refuses one that names none with 404. */
internal class WebhookTenantFilter : OncePerRequestFilter() {
    override fun doFilterInternal(
        request: HttpServletRequest,
        response: HttpServletResponse,
        chain: FilterChain,
    ) {
        val segments = request.requestURI.removePrefix(request.contextPath).trim('/').split('/')
        val tenant = segments.takeIf { it.size == SEGMENTS }?.get(2)?.let(TenantReference::parse)?.first
        if (tenant == null) {
            response.sendError(HttpServletResponse.SC_NOT_FOUND)
            return
        }
        MDC.putCloseable(MDC_TENANT, tenant.toString()).use {
            TenantContext.runAs(tenant) { ActorContext.runAs(Actor.SYSTEM) { chain.doFilter(request, response) } }
        }
    }

    private companion object {
        const val MDC_TENANT = "tenantId"

        /** `webhooks`, the kind, and the reference. */
        const val SEGMENTS = 3
    }
}

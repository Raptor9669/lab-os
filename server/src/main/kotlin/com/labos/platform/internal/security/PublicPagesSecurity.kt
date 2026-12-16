package com.labos.platform.internal.security

import com.labos.platform.PublicPageKind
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
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter.ReferrerPolicy
import org.springframework.web.filter.OncePerRequestFilter

/**
 * Pages anyone may open with no sign-in, such as a report's verification page (ADR-048), in a
 * filter chain of their own behind the patient pages'. Like those, they create no session and set
 * no cookie, so they need no CSRF token; unlike those, they run as no one, and may load scripts from
 * the server itself, such as one that hashes a file in the browser. They post no forms.
 */
@Configuration(proxyBeanMethods = false)
internal class PublicPagesSecurity {
    @Bean
    @Order(Ordered.HIGHEST_PRECEDENCE + 2)
    fun publicPagesFilterChain(
        http: HttpSecurity,
        kinds: List<PublicPageKind>,
    ): SecurityFilterChain {
        // With no kinds, the chain matches nothing rather than everything.
        val paths = kinds.map { "/${it.prefix}/**" }.ifEmpty { listOf(NOTHING) }
        http
            .securityMatcher(*paths.toTypedArray())
            .authorizeHttpRequests { it.anyRequest().permitAll() }
            .sessionManagement { it.sessionCreationPolicy(SessionCreationPolicy.STATELESS) }
            .securityContext { it.securityContextRepository(RequestAttributeSecurityContextRepository()) }
            .requestCache { it.disable() }
            .csrf { it.disable() }
            .headers { headers ->
                headers.contentSecurityPolicy { it.policyDirectives(CONTENT_SECURITY_POLICY) }
                headers.httpStrictTransportSecurity { it.includeSubDomains(true).maxAgeInSeconds(HSTS_MAX_AGE_SECONDS) }
                headers.referrerPolicy { it.policy(ReferrerPolicy.NO_REFERRER) }
                headers.frameOptions { it.deny() }
            }.addFilterAfter(PublicPageFilter(kinds), AuthorizationFilter::class.java)
        return http.build()
    }

    private companion object {
        const val HSTS_MAX_AGE_SECONDS = 31_536_000L
        const val NOTHING = "/.no-public-pages"

        /** Scripts, styles and images from here only; nothing is posted or fetched. */
        val CONTENT_SECURITY_POLICY =
            listOf(
                "default-src 'none'",
                "script-src 'self'",
                "style-src 'self'",
                "img-src 'self' data:",
                "connect-src 'none'",
                "base-uri 'none'",
                "frame-ancestors 'none'",
                "form-action 'none'",
            ).joinToString("; ")
    }
}

/** Runs a public page's request for the tenant its reference names, as no one (ADR-048). */
internal class PublicPageFilter(
    kinds: List<PublicPageKind>,
) : OncePerRequestFilter() {
    private val prefixes: Set<String> = kinds.map { it.prefix }.toSet()

    init {
        kinds.forEach { require(PREFIX_FORMAT.matches(it.prefix)) { "Public page prefix ${it.prefix} is one letter" } }
        require(prefixes.size == kinds.size) { "Two kinds of public page share a prefix" }
    }

    override fun doFilterInternal(
        request: HttpServletRequest,
        response: HttpServletResponse,
        chain: FilterChain,
    ) {
        val segments = request.requestURI.removePrefix(request.contextPath).trim('/').split('/')
        val tenant = segments.getOrNull(1)?.let(TenantReference::parse)?.first
        if (segments.first() !in prefixes || tenant == null) {
            chain.doFilter(request, response)
            return
        }
        MDC.putCloseable(MDC_TENANT, tenant.toString()).use {
            TenantContext.runAs(tenant) { chain.doFilter(request, response) }
        }
    }

    private companion object {
        const val MDC_TENANT = "tenantId"
        val PREFIX_FORMAT = Regex("^[a-z]$")
    }
}

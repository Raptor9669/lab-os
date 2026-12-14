package com.labos.platform.internal.security

import com.labos.platform.Actor
import com.labos.platform.ActorContext
import com.labos.platform.PatientLinkKind
import com.labos.platform.PatientLinkToken
import com.labos.platform.TenantContext
import com.labos.platform.internal.patientpages.PatientPagesConfiguration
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
 * The pages patients open from the lab's links (ADR-031), in a filter chain of their own, ahead of
 * the staff's and behind the ops console's, so the ops host never serves them.
 *
 * The link's token is the patient's credential, and it is in the address, not in the browser:
 * these pages create no session and set no cookie. That is also why they need no CSRF token: with
 * no credential the browser sends by itself, a forged request would need the very token it was
 * after. Headers are the staff web's, except that no Referer ever carries a token away, and caches
 * keep nothing.
 */
@Configuration(proxyBeanMethods = false)
internal class PatientPagesSecurity {
    @Bean
    @Order(Ordered.HIGHEST_PRECEDENCE + 1)
    fun patientPagesFilterChain(
        http: HttpSecurity,
        kinds: List<PatientLinkKind>,
    ): SecurityFilterChain {
        val paths = kinds.map { "/${it.prefix}/**" } + "${PatientPagesConfiguration.ASSETS_PATH}/**"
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
            }.addFilterAfter(PatientLinkFilter(kinds), AuthorizationFilter::class.java)
        return http.build()
    }

    private companion object {
        const val HSTS_MAX_AGE_SECONDS = 31_536_000L

        /** No scripts are needed, but the stylesheet and images come from here; forms post only here. */
        val CONTENT_SECURITY_POLICY =
            listOf(
                "default-src 'none'",
                "style-src 'self'",
                "img-src 'self' data:",
                "base-uri 'none'",
                "frame-ancestors 'none'",
                "form-action 'self'",
            ).joinToString("; ")
    }
}

/**
 * Runs a request for a patient link's page for the token's tenant, as the patient the link names
 * (ADR-031), the way [StaffContextFilter] runs a staff member's. A token that names no open link
 * leaves the request with no actor, so the page's permission check refuses it.
 */
internal class PatientLinkFilter(
    kinds: List<PatientLinkKind>,
) : OncePerRequestFilter() {
    private val kinds: Map<String, PatientLinkKind> = kinds.associateBy { it.prefix }

    init {
        kinds.forEach { kind -> require(PatientLinkKind.PREFIX_FORMAT.matches(kind.prefix)) { "Link prefix ${kind.prefix} is one letter" } }
        require(this.kinds.size == kinds.size) { "Two kinds of patient link share a prefix" }
    }

    override fun doFilterInternal(
        request: HttpServletRequest,
        response: HttpServletResponse,
        chain: FilterChain,
    ) {
        val segments = request.requestURI.removePrefix(request.contextPath).trim('/').split('/')
        val kind = kinds[segments.first()]
        val token = segments.getOrNull(1)?.let(PatientLinkToken::parse)
        if (kind == null || token == null) {
            chain.doFilter(request, response)
            return
        }
        MDC.putCloseable(MDC_TENANT, token.tenantId.toString()).use {
            TenantContext.runAs(token.tenantId) {
                val patient = kind.patientFor(token)
                if (patient == null) {
                    chain.doFilter(request, response)
                } else {
                    ActorContext.runAs(Actor.patient(patient)) { chain.doFilter(request, response) }
                }
            }
        }
    }

    private companion object {
        const val MDC_TENANT = "tenantId"
    }
}

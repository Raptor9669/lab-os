package com.labos.platform.internal.security

import com.labos.platform.PatientLinkKind
import com.labos.platform.PublicPageKind
import com.labos.platform.internal.patientpages.PatientPagesConfiguration
import com.labos.platform.internal.web.ProblemResponseWriter
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.core.Ordered
import org.springframework.core.annotation.Order
import org.springframework.security.config.annotation.web.builders.HttpSecurity
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository
import org.springframework.security.web.SecurityFilterChain
import org.springframework.security.web.access.intercept.AuthorizationFilter
import org.springframework.security.web.context.SecurityContextRepository
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher
import org.springframework.security.web.util.matcher.OrRequestMatcher
import org.springframework.security.web.util.matcher.RequestMatcher
import tools.jackson.databind.json.JsonMapper
import java.time.Clock

/**
 * Browser sessions for our own team, on the ops console's host only (ADR-035), in a filter chain
 * ahead of every other. A request to that host meets only this chain: operators sign in through
 * the ops realm, everything under /ops needs an operator's session, and the staff API, staff
 * sign-in and the patient pages are refused here.
 */
@Configuration(proxyBeanMethods = false)
internal class OpsConsoleSecurity {
    @Bean
    @Order(Ordered.HIGHEST_PRECEDENCE)
    fun opsConsoleFilterChain(
        http: HttpSecurity,
        properties: OpsConsoleProperties,
        signIn: SignInProperties,
        clientRegistrations: ClientRegistrationRepository,
        securityContexts: SecurityContextRepository,
        patientLinks: List<PatientLinkKind>,
        publicPages: List<PublicPageKind>,
        problems: ProblemResponseWriter,
        mapper: JsonMapper,
        clock: Clock,
    ): SecurityFilterChain {
        val paths = PathPatternRequestMatcher.withDefaults()
        val api = paths.matcher(API_PATTERN)
        val staffApi = paths.matcher("/api/**")
        val pages = (patientLinks.map { it.prefix } + publicPages.map { it.prefix }).map { "/$it/**" }
        val refused = listOf("/actuator/**", "/support/**", "${PatientPagesConfiguration.ASSETS_PATH}/**") + pages
        http
            .securityMatcher(onHost(properties.host))
            .authorizeHttpRequests { requests ->
                requests
                    .requestMatchers(api)
                    .access(signedInAs<OperatorOidcUser>())
                    .requestMatchers(staffApi)
                    .denyAll()
                    .requestMatchers(*refused.map(paths::matcher).toTypedArray())
                    .denyAll()
                    .anyRequest()
                    .permitAll()
            }.browserSession(
                BrowserSignIn(REGISTRATION_ID, properties.issuer, OperatorOidcUserService(clock)),
                api = OrRequestMatcher(api, staffApi),
                signIn.secureCookies,
                clientRegistrations,
                securityContexts,
                problems,
                mapper,
            ).addFilterAfter(OperatorContextFilter(clock, properties.maxSessionLifetime, problems), AuthorizationFilter::class.java)
        return http.build()
    }

    /** Matches the ops console's host, as the request names it (behind a proxy, its forwarded host). */
    private fun onHost(host: String): RequestMatcher = RequestMatcher { request -> request.serverName.equals(host, ignoreCase = true) }

    companion object {
        const val REGISTRATION_ID = "ops"
        const val API_PATTERN = "/ops/**"
    }
}

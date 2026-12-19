package com.labos.platform.internal.security

import com.labos.platform.SupportAccess
import com.labos.platform.internal.web.ProblemResponseWriter
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.http.HttpMethod
import org.springframework.security.config.annotation.web.builders.HttpSecurity
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository
import org.springframework.security.oauth2.client.registration.InMemoryClientRegistrationRepository
import org.springframework.security.oauth2.core.oidc.OidcScopes
import org.springframework.security.web.SecurityFilterChain
import org.springframework.security.web.access.intercept.AuthorizationFilter
import org.springframework.security.web.context.DelegatingSecurityContextRepository
import org.springframework.security.web.context.HttpSessionSecurityContextRepository
import org.springframework.security.web.context.RequestAttributeSecurityContextRepository
import org.springframework.security.web.context.SecurityContextRepository
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher
import org.springframework.security.web.util.matcher.OrRequestMatcher
import org.springframework.session.web.http.CookieSerializer
import org.springframework.session.web.http.DefaultCookieSerializer
import tools.jackson.databind.json.JsonMapper
import java.time.Clock

/**
 * Browser sessions for staff (implementation guide §8.2, §8.7), on every host but the ops
 * console's (ADR-035), whose chain [OpsConsoleSecurity] defines.
 *
 * Everything under /api needs a staff member's session; the ops API is refused here, even to a
 * session that has one, because only the ops host serves it.
 */
@Configuration(proxyBeanMethods = false)
@EnableWebSecurity
@EnableConfigurationProperties(OpsConsoleProperties::class)
internal class SecurityConfiguration {
    @Bean
    fun securityContextRepository(): SecurityContextRepository =
        DelegatingSecurityContextRepository(RequestAttributeSecurityContextRepository(), HttpSessionSecurityContextRepository())

    /**
     * The session cookie: HttpOnly, SameSite=Strict and Secure (guide §8.2), and host-only, so the
     * staff web and the ops console never share one. Defined here rather than through
     * `server.servlet.session.cookie`, which Spring Boot applies only to an embedded server, so
     * tests check the very cookie production sends.
     */
    @Bean
    fun sessionCookieSerializer(properties: SignInProperties): CookieSerializer =
        DefaultCookieSerializer().apply {
            setCookieName(SESSION_COOKIE)
            setCookiePath("/")
            setUseHttpOnlyCookie(true)
            setSameSite(SAME_SITE)
            setUseSecureCookie(properties.secureCookies)
        }

    /** Both apps' Keycloak clients. Each chain starts and completes only its own sign-in. */
    @Bean
    fun clientRegistrationRepository(
        staff: SignInProperties,
        ops: OpsConsoleProperties,
    ): ClientRegistrationRepository =
        InMemoryClientRegistrationRepository(
            keycloakRegistration(
                STAFF_REGISTRATION,
                "Lab OS staff",
                staff.issuerUrl,
                staff.clientId,
                staff.clientSecret,
                OidcScopes.OPENID,
                StaffOidcUserService.ORGANIZATION_CLAIM,
            ),
            keycloakRegistration(
                OpsConsoleSecurity.REGISTRATION_ID,
                "Lab OS ops console",
                ops.issuerUrl,
                ops.clientId,
                ops.clientSecret,
                OidcScopes.OPENID,
                OidcScopes.PROFILE,
                OidcScopes.EMAIL,
            ),
        )

    @Bean
    fun securityFilterChain(
        http: HttpSecurity,
        properties: SignInProperties,
        clientRegistrations: ClientRegistrationRepository,
        oidcUserService: StaffOidcUserService,
        securityContexts: SecurityContextRepository,
        problems: ProblemResponseWriter,
        mapper: JsonMapper,
        clock: Clock,
        supportAccess: SupportAccess,
    ): SecurityFilterChain {
        val paths = PathPatternRequestMatcher.withDefaults()
        val api = paths.matcher("/api/**")
        val opsApi = paths.matcher(OpsConsoleSecurity.API_PATTERN)
        http
            .authorizeHttpRequests { requests ->
                requests
                    // A shared PC's lock screen: the PC's cookie is the credential, which the use case checks (ADR-060).
                    .requestMatchers(HttpMethod.GET, SharedDeviceCookies.PATH)
                    .permitAll()
                    .requestMatchers(HttpMethod.POST, "${SharedDeviceCookies.PATH}/unlock")
                    .permitAll()
                    // A staff member, or one of our team in a support session the lab admin approved (ADR-089).
                    .requestMatchers(api)
                    .access(signedInAsEither<StaffPrincipal, SupportPrincipal>())
                    .requestMatchers(opsApi)
                    .denyAll()
                    .requestMatchers("/actuator/health/**", "/actuator/info")
                    .permitAll()
                    .requestMatchers("/actuator/**")
                    .denyAll()
                    .anyRequest()
                    .permitAll()
            }.browserSession(
                BrowserSignIn(STAFF_REGISTRATION, properties.issuer, oidcUserService),
                api = OrRequestMatcher(api, opsApi),
                properties.secureCookies,
                clientRegistrations,
                securityContexts,
                problems,
                mapper,
            ).addFilterAfter(
                StaffContextFilter(clock, properties.maxSessionLifetime, problems, supportAccess),
                AuthorizationFilter::class.java,
            )
            .addFilterAfter(SharedDeviceFilter(), StaffContextFilter::class.java)
        return http.build()
    }

    private companion object {
        const val SESSION_COOKIE = "LABOS_SESSION"
        const val STAFF_REGISTRATION = "staff"
    }
}

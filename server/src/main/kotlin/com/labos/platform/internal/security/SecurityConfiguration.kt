package com.labos.platform.internal.security

import com.labos.platform.internal.web.ProblemDetails
import com.labos.platform.internal.web.ProblemResponseWriter
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.http.HttpStatus
import org.springframework.security.config.annotation.web.builders.HttpSecurity
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity
import org.springframework.security.oauth2.client.oidc.web.logout.OidcClientInitiatedLogoutSuccessHandler
import org.springframework.security.oauth2.client.registration.ClientRegistration
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository
import org.springframework.security.oauth2.client.registration.InMemoryClientRegistrationRepository
import org.springframework.security.oauth2.core.AuthorizationGrantType
import org.springframework.security.oauth2.core.ClientAuthenticationMethod
import org.springframework.security.oauth2.core.oidc.IdTokenClaimNames
import org.springframework.security.oauth2.core.oidc.OidcScopes
import org.springframework.security.web.AuthenticationEntryPoint
import org.springframework.security.web.SecurityFilterChain
import org.springframework.security.web.access.AccessDeniedHandler
import org.springframework.security.web.access.intercept.AuthorizationFilter
import org.springframework.security.web.authentication.LoginUrlAuthenticationEntryPoint
import org.springframework.security.web.context.DelegatingSecurityContextRepository
import org.springframework.security.web.context.HttpSessionSecurityContextRepository
import org.springframework.security.web.context.RequestAttributeSecurityContextRepository
import org.springframework.security.web.context.SecurityContextRepository
import org.springframework.security.web.csrf.CookieCsrfTokenRepository
import org.springframework.security.web.csrf.CsrfException
import org.springframework.security.web.csrf.CsrfFilter
import org.springframework.security.web.csrf.CsrfTokenRepository
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter.ReferrerPolicy
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher
import org.springframework.security.web.util.matcher.RequestMatcher
import org.springframework.session.web.http.CookieSerializer
import org.springframework.session.web.http.DefaultCookieSerializer
import tools.jackson.databind.json.JsonMapper
import java.time.Clock

/**
 * Browser sessions for staff (implementation guide §8.2, §8.7).
 *
 * The server is the backend-for-frontend: it runs the Keycloak sign-in (authorization code with
 * PKCE) and keeps the tokens, and the browser holds only an HttpOnly, SameSite=Strict session
 * cookie and a CSRF token. Everything under /api needs a session and answers with problems; the
 * staff web's own files are public, because all data comes through /api.
 */
@Configuration(proxyBeanMethods = false)
@EnableWebSecurity
internal class SecurityConfiguration {
    @Bean
    fun securityContextRepository(): SecurityContextRepository =
        DelegatingSecurityContextRepository(RequestAttributeSecurityContextRepository(), HttpSessionSecurityContextRepository())

    /**
     * The session cookie: HttpOnly, SameSite=Strict and Secure (guide §8.2). Defined here rather than
     * through `server.servlet.session.cookie`, which Spring Boot applies only to an embedded server,
     * so tests check the very cookie production sends.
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

    @Bean
    fun clientRegistrationRepository(properties: SignInProperties): ClientRegistrationRepository =
        InMemoryClientRegistrationRepository(staffRegistration(properties))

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
    ): SecurityFilterChain {
        val api = PathPatternRequestMatcher.withDefaults().matcher("/api/**")
        http
            .authorizeHttpRequests { requests ->
                requests
                    .requestMatchers(api)
                    .authenticated()
                    .requestMatchers("/actuator/health/**", "/actuator/info")
                    .permitAll()
                    .requestMatchers("/actuator/**")
                    .denyAll()
                    .anyRequest()
                    .permitAll()
            }.securityContext { it.securityContextRepository(securityContexts) }
            .requestCache { it.disable() }
            .oauth2Login { login ->
                login
                    .loginPage(LOGIN_PATH)
                    .authorizationEndpoint { it.authorizationRequestResolver(StaffAuthorizationRequestResolver(clientRegistrations)) }
                    .userInfoEndpoint { it.oidcUserService(oidcUserService) }
                    .defaultSuccessUrl("/", true)
                    .failureHandler(SignInFailureHandler())
            }.logout { logout ->
                logout.logoutSuccessHandler(
                    OidcClientInitiatedLogoutSuccessHandler(clientRegistrations).apply {
                        setPostLogoutRedirectUri("{baseUrl}/")
                        setRedirectStrategy(SignOutRedirectStrategy(mapper))
                    },
                )
            }.csrf { it.spa().csrfTokenRepository(csrfTokenRepository(properties)) }
            .exceptionHandling { handling ->
                handling.authenticationEntryPoint(entryPoint(api, problems))
                handling.accessDeniedHandler(accessDeniedHandler(problems))
            }.headers { headers ->
                headers.contentSecurityPolicy { it.policyDirectives(contentSecurityPolicy(properties)) }
                headers.httpStrictTransportSecurity { it.includeSubDomains(true).maxAgeInSeconds(HSTS_MAX_AGE_SECONDS) }
                headers.referrerPolicy { it.policy(ReferrerPolicy.SAME_ORIGIN) }
                headers.frameOptions { it.deny() }
            }.addFilterAfter(CsrfCookieFilter(), CsrfFilter::class.java)
            .addFilterAfter(StaffContextFilter(clock, properties.maxSessionLifetime, problems), AuthorizationFilter::class.java)
        return http.build()
    }

    /** The CSRF token in a cookie the staff web can read, so it can echo it in the X-XSRF-TOKEN header. */
    private fun csrfTokenRepository(properties: SignInProperties): CsrfTokenRepository =
        CookieCsrfTokenRepository.withHttpOnlyFalse().apply {
            setCookieCustomizer { it.sameSite(SAME_SITE).secure(properties.secureCookies) }
        }

    /** API calls get a 401 problem the staff web acts on; anything else is sent to sign in. */
    private fun entryPoint(
        api: RequestMatcher,
        problems: ProblemResponseWriter,
    ): AuthenticationEntryPoint {
        val signIn = LoginUrlAuthenticationEntryPoint(LOGIN_PATH)
        return AuthenticationEntryPoint { request, response, exception ->
            if (api.matches(request)) {
                problems.write(response, ProblemDetails.of(HttpStatus.UNAUTHORIZED, "PLATFORM_NOT_SIGNED_IN", "Sign in first"))
            } else {
                signIn.commence(request, response, exception)
            }
        }
    }

    private fun accessDeniedHandler(problems: ProblemResponseWriter): AccessDeniedHandler =
        AccessDeniedHandler { _, response, exception ->
            val problem =
                if (exception is CsrfException) {
                    ProblemDetails.of(HttpStatus.FORBIDDEN, "PLATFORM_CSRF_TOKEN_INVALID", "The CSRF token is missing or invalid")
                } else {
                    ProblemDetails.of(HttpStatus.FORBIDDEN, "PLATFORM_PERMISSION_DENIED", "Not permitted")
                }
            problems.write(response, problem)
        }

    /** No inline scripts or styles, no framing, and forms post only here or to sign-out at Keycloak (guide §8.7). */
    private fun contentSecurityPolicy(properties: SignInProperties): String {
        val keycloak = properties.issuer.let { "${it.scheme}://${it.rawAuthority}" }
        return listOf(
            "default-src 'self'",
            "script-src 'self'",
            "style-src 'self'",
            "img-src 'self' data:",
            "font-src 'self'",
            "connect-src 'self'",
            "object-src 'none'",
            "base-uri 'self'",
            "frame-ancestors 'none'",
            "form-action 'self' $keycloak",
        ).joinToString("; ")
    }

    /** Keycloak's endpoints follow from the issuer, so the server starts without fetching its discovery document. */
    private fun staffRegistration(properties: SignInProperties): ClientRegistration {
        val endpoints = "${properties.issuerUrl}/protocol/openid-connect"
        return ClientRegistration
            .withRegistrationId(REGISTRATION_ID)
            .clientName("Lab OS staff")
            .clientId(properties.clientId)
            .clientSecret(properties.clientSecret)
            .clientAuthenticationMethod(ClientAuthenticationMethod.CLIENT_SECRET_BASIC)
            .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
            .redirectUri("{baseUrl}/login/oauth2/code/{registrationId}")
            .scope(OidcScopes.OPENID, StaffOidcUserService.ORGANIZATION_CLAIM)
            .authorizationUri("$endpoints/auth")
            .tokenUri("$endpoints/token")
            .jwkSetUri("$endpoints/certs")
            .issuerUri(properties.issuerUrl)
            .userNameAttributeName(IdTokenClaimNames.SUB)
            .providerConfigurationMetadata(mapOf("end_session_endpoint" to "$endpoints/logout"))
            .clientSettings(ClientRegistration.ClientSettings.builder().requireProofKey(true).build())
            .build()
    }

    private companion object {
        const val SESSION_COOKIE = "LABOS_SESSION"
        const val SAME_SITE = "Strict"
        const val REGISTRATION_ID = "staff"
        const val LOGIN_PATH = "${StaffAuthorizationRequestResolver.AUTHORIZATION_BASE_URI}/$REGISTRATION_ID"
        const val HSTS_MAX_AGE_SECONDS = 31_536_000L
    }
}

package com.labos.platform.internal.security

import com.labos.platform.internal.web.ProblemDetails
import com.labos.platform.internal.web.ProblemResponseWriter
import org.springframework.http.HttpStatus
import org.springframework.security.authorization.AuthorizationDecision
import org.springframework.security.authorization.AuthorizationManager
import org.springframework.security.config.annotation.web.builders.HttpSecurity
import org.springframework.security.oauth2.client.oidc.userinfo.OidcUserRequest
import org.springframework.security.oauth2.client.oidc.web.logout.OidcClientInitiatedLogoutSuccessHandler
import org.springframework.security.oauth2.client.registration.ClientRegistration
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository
import org.springframework.security.oauth2.client.userinfo.OAuth2UserService
import org.springframework.security.oauth2.core.AuthorizationGrantType
import org.springframework.security.oauth2.core.ClientAuthenticationMethod
import org.springframework.security.oauth2.core.oidc.IdTokenClaimNames
import org.springframework.security.oauth2.core.oidc.user.OidcUser
import org.springframework.security.web.AuthenticationEntryPoint
import org.springframework.security.web.access.AccessDeniedHandler
import org.springframework.security.web.access.intercept.RequestAuthorizationContext
import org.springframework.security.web.authentication.LoginUrlAuthenticationEntryPoint
import org.springframework.security.web.context.SecurityContextRepository
import org.springframework.security.web.csrf.CookieCsrfTokenRepository
import org.springframework.security.web.csrf.CsrfException
import org.springframework.security.web.csrf.CsrfFilter
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter.ReferrerPolicy
import org.springframework.security.web.util.matcher.RequestMatcher
import tools.jackson.databind.json.JsonMapper
import java.net.URI

/*
 * What the staff web and the ops console share (implementation guide §8.2, §8.7, ADR-035). The
 * server is the backend-for-frontend: it runs the Keycloak sign-in (authorization code with PKCE)
 * and keeps the tokens, and the browser holds only an HttpOnly, SameSite=Strict session cookie and
 * a CSRF token. API calls answer with problems; the app's own files are public, because all data
 * comes through the API.
 */

/** One app's sign-in: its Keycloak client registration, and who it turns the sign-in into. */
internal class BrowserSignIn(
    val registrationId: String,
    /** The realm's issuer, which is also where the browser is sent to sign in. */
    val issuer: URI,
    val userService: OAuth2UserService<OidcUserRequest, OidcUser>,
) {
    val signInPath: String get() = SignInRequestResolver.signInPath(registrationId)
}

/**
 * Applies the session, CSRF, problem and header rules every browser app shares, with Keycloak
 * sign-in and sign-out through [signIn] only. Requests matching [api] get problems instead of a
 * redirect to sign in.
 */
internal fun HttpSecurity.browserSession(
    signIn: BrowserSignIn,
    api: RequestMatcher,
    secureCookies: Boolean,
    clientRegistrations: ClientRegistrationRepository,
    securityContexts: SecurityContextRepository,
    problems: ProblemResponseWriter,
    mapper: JsonMapper,
): HttpSecurity =
    securityContext { it.securityContextRepository(securityContexts) }
        .requestCache { it.disable() }
        .oauth2Login { login ->
            login
                .loginPage(signIn.signInPath)
                .loginProcessingUrl(SignInRequestResolver.callbackPath(signIn.registrationId))
                .authorizationEndpoint {
                    it.authorizationRequestResolver(SignInRequestResolver(clientRegistrations, signIn.registrationId))
                }
                .userInfoEndpoint { it.oidcUserService(signIn.userService) }
                .defaultSuccessUrl("/", true)
                .failureHandler(SignInFailureHandler())
        }.logout { logout ->
            logout.logoutSuccessHandler(
                OidcClientInitiatedLogoutSuccessHandler(clientRegistrations).apply {
                    setPostLogoutRedirectUri("{baseUrl}/")
                    setRedirectStrategy(SignOutRedirectStrategy(mapper))
                },
            )
        }.csrf { csrf ->
            // The CSRF token in a cookie the app can read, so it can echo it in the X-XSRF-TOKEN header.
            val tokens =
                CookieCsrfTokenRepository.withHttpOnlyFalse().apply {
                    setCookieCustomizer { it.sameSite(SAME_SITE).secure(secureCookies) }
                }
            csrf.spa().csrfTokenRepository(tokens)
        }.exceptionHandling { handling ->
            handling.authenticationEntryPoint(entryPoint(api, signIn.signInPath, problems))
            handling.accessDeniedHandler(accessDeniedHandler(problems))
        }.headers { headers ->
            headers.contentSecurityPolicy { it.policyDirectives(contentSecurityPolicy(signIn.issuer)) }
            headers.httpStrictTransportSecurity { it.includeSubDomains(true).maxAgeInSeconds(HSTS_MAX_AGE_SECONDS) }
            headers.referrerPolicy { it.policy(ReferrerPolicy.SAME_ORIGIN) }
            headers.frameOptions { it.deny() }
        }.addFilterAfter(CsrfCookieFilter(), CsrfFilter::class.java)

/** Allows a request whose session belongs to a principal of type [P], and no other. */
internal inline fun <reified P : Any> signedInAs(): AuthorizationManager<RequestAuthorizationContext> =
    AuthorizationManager { authentication, _ -> AuthorizationDecision(authentication.get()?.principal is P) }

/** Grants a request whose principal is a [A] or a [B]. */
internal inline fun <reified A : Any, reified B : Any> signedInAsEither(): AuthorizationManager<RequestAuthorizationContext> =
    AuthorizationManager { authentication, _ ->
        val principal = authentication.get()?.principal
        AuthorizationDecision(principal is A || principal is B)
    }

/** Keycloak's endpoints follow from the issuer, so the server starts without fetching its discovery document. */
internal fun keycloakRegistration(
    registrationId: String,
    clientName: String,
    issuerUrl: String,
    clientId: String,
    clientSecret: String,
    vararg scopes: String,
): ClientRegistration {
    val endpoints = "$issuerUrl/protocol/openid-connect"
    return ClientRegistration
        .withRegistrationId(registrationId)
        .clientName(clientName)
        .clientId(clientId)
        .clientSecret(clientSecret)
        .clientAuthenticationMethod(ClientAuthenticationMethod.CLIENT_SECRET_BASIC)
        .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
        .redirectUri("{baseUrl}/login/oauth2/code/{registrationId}")
        .scope(*scopes)
        .authorizationUri("$endpoints/auth")
        .tokenUri("$endpoints/token")
        .jwkSetUri("$endpoints/certs")
        .issuerUri(issuerUrl)
        .userNameAttributeName(IdTokenClaimNames.SUB)
        .providerConfigurationMetadata(mapOf("end_session_endpoint" to "$endpoints/logout"))
        .clientSettings(ClientRegistration.ClientSettings.builder().requireProofKey(true).build())
        .build()
}

/** API calls get a 401 problem the app acts on; anything else is sent to sign in. */
private fun entryPoint(
    api: RequestMatcher,
    signInPath: String,
    problems: ProblemResponseWriter,
): AuthenticationEntryPoint {
    val signIn = LoginUrlAuthenticationEntryPoint(signInPath)
    return AuthenticationEntryPoint { request, response, exception ->
        if (api.matches(request)) {
            problems.write(request, response, ProblemDetails.of(HttpStatus.UNAUTHORIZED, "PLATFORM_NOT_SIGNED_IN", "Sign in first"))
        } else {
            signIn.commence(request, response, exception)
        }
    }
}

private fun accessDeniedHandler(problems: ProblemResponseWriter): AccessDeniedHandler =
    AccessDeniedHandler { request, response, exception ->
        val problem =
            if (exception is CsrfException) {
                ProblemDetails.of(HttpStatus.FORBIDDEN, "PLATFORM_CSRF_TOKEN_INVALID", "The CSRF token is missing or invalid")
            } else {
                ProblemDetails.of(HttpStatus.FORBIDDEN, "PLATFORM_PERMISSION_DENIED", "Not permitted")
            }
        problems.write(request, response, problem)
    }

/** No inline scripts or styles, no framing, and forms post only here or to sign-out at Keycloak (guide §8.7). */
private fun contentSecurityPolicy(issuer: URI): String {
    val keycloak = "${issuer.scheme}://${issuer.rawAuthority}"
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

internal const val SAME_SITE = "Strict"
private const val HSTS_MAX_AGE_SECONDS = 31_536_000L

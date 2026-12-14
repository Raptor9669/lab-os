package com.labos.platform.internal.security

import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.security.core.AuthenticationException
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository
import org.springframework.security.oauth2.client.web.DefaultOAuth2AuthorizationRequestResolver
import org.springframework.security.oauth2.client.web.OAuth2AuthorizationRequestResolver
import org.springframework.security.oauth2.core.OAuth2AuthenticationException
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest
import org.springframework.security.oauth2.core.endpoint.OAuth2ParameterNames
import org.springframework.security.web.DefaultRedirectStrategy
import org.springframework.security.web.authentication.AuthenticationFailureHandler

/**
 * Starts the Keycloak sign-in for one client registration only, so a host never starts another
 * host's sign-in. It asks for every factor afresh when the app adds `prompt=login`. Without it,
 * Keycloak would reuse its own session, which can lack the second factor the server requires
 * (see [StaffOidcUserService.requireSecondFactor]). PKCE and the nonce are Spring's defaults
 * either way.
 */
internal class SignInRequestResolver(
    clientRegistrations: ClientRegistrationRepository,
    private val registrationId: String,
) : OAuth2AuthorizationRequestResolver {
    private val standard = DefaultOAuth2AuthorizationRequestResolver(clientRegistrations, AUTHORIZATION_BASE_URI)
    private val afresh =
        DefaultOAuth2AuthorizationRequestResolver(clientRegistrations, AUTHORIZATION_BASE_URI).apply {
            setAuthorizationRequestCustomizer { it.additionalParameters { parameters -> parameters[PROMPT] = LOGIN } }
        }

    override fun resolve(request: HttpServletRequest): OAuth2AuthorizationRequest? =
        resolverFor(request).resolve(request)?.takeIf(::isOurs)

    override fun resolve(
        request: HttpServletRequest,
        clientRegistrationId: String,
    ): OAuth2AuthorizationRequest? =
        if (clientRegistrationId ==
            registrationId
        ) {
            resolverFor(request).resolve(request, clientRegistrationId)
        } else {
            null
        }

    private fun isOurs(authorization: OAuth2AuthorizationRequest): Boolean =
        authorization.getAttribute<String>(OAuth2ParameterNames.REGISTRATION_ID) == registrationId

    /** Only `prompt=login` passes through; Keycloak never sees any other value from the browser. */
    private fun resolverFor(request: HttpServletRequest) = if (request.getParameter(PROMPT) == LOGIN) afresh else standard

    companion object {
        const val AUTHORIZATION_BASE_URI = "/oauth2/authorization"
        const val PROMPT = "prompt"
        const val LOGIN = "login"

        /** Where the app sends the browser to sign in through [registrationId]. */
        fun signInPath(registrationId: String): String = "$AUTHORIZATION_BASE_URI/$registrationId"

        /** Where Keycloak sends the browser back to, for [registrationId] only. */
        fun callbackPath(registrationId: String): String = "/login/oauth2/code/$registrationId"
    }
}

/**
 * Sends a failed sign-in back to the app that started it, saying why in `?sign-in=`: `second-factor` when
 * the person must sign in again with a code, `failed` for anything else, such as no staff account.
 */
internal class SignInFailureHandler : AuthenticationFailureHandler {
    private val redirects = DefaultRedirectStrategy()

    override fun onAuthenticationFailure(
        request: HttpServletRequest,
        response: HttpServletResponse,
        exception: AuthenticationException,
    ) {
        val secondFactor = (exception as? OAuth2AuthenticationException)?.error?.errorCode == StaffOidcUserService.SECOND_FACTOR_REQUIRED
        redirects.sendRedirect(request, response, if (secondFactor) SECOND_FACTOR_URL else FAILED_URL)
    }

    companion object {
        const val SECOND_FACTOR_URL = "/?sign-in=second-factor"
        const val FAILED_URL = "/?sign-in=failed"
    }
}

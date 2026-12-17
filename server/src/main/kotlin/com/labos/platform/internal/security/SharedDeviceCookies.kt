package com.labos.platform.internal.security

import com.labos.platform.TenantToken
import jakarta.servlet.http.HttpServletRequest
import org.springframework.http.HttpHeaders
import org.springframework.http.ResponseCookie
import org.springframework.stereotype.Component
import org.springframework.web.context.request.RequestContextHolder
import org.springframework.web.context.request.ServletRequestAttributes
import java.time.Duration

/**
 * The LABOS_DEVICE cookie that makes a browser one of the lab's shared PCs (ADR-060): HttpOnly,
 * Secure and SameSite=Strict, kept 400 days, the most browsers keep a cookie, and sent only to
 * the shared PC's own API, so no other request carries it.
 */
@Component
internal class SharedDeviceCookies(
    private val properties: SignInProperties,
) {
    /** The token the current request's cookie holds, if it holds one. */
    fun current(): TenantToken? = tokenOf(request())

    /** Gives the browser [token] in its cookie, in place of any it held. */
    fun give(token: TenantToken) {
        val attributes = attributes()
        val cookie =
            ResponseCookie
                .from(NAME, token.value)
                .httpOnly(true)
                .secure(properties.secureCookies)
                .sameSite(SAME_SITE)
                .path(attributes.request.contextPath + PATH)
                .maxAge(MAX_AGE)
                .build()
        checkNotNull(attributes.response) { "No response to give the cookie with" }.addHeader(HttpHeaders.SET_COOKIE, cookie.toString())
    }

    private fun request(): HttpServletRequest = attributes().request

    private fun attributes(): ServletRequestAttributes = RequestContextHolder.currentRequestAttributes() as ServletRequestAttributes

    companion object {
        const val NAME = "LABOS_DEVICE"

        /** The shared PC's own API, the only path the cookie goes to. */
        const val PATH = "/api/v1/platform/this-device"
        private const val SAME_SITE = "Strict"
        private val MAX_AGE: Duration = Duration.ofDays(400)

        fun tokenOf(request: HttpServletRequest): TenantToken? =
            request.cookies
                ?.firstOrNull { it.name == NAME }
                ?.value
                ?.let(TenantToken::parse)
    }
}

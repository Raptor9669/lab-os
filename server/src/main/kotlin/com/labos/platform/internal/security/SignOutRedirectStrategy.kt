package com.labos.platform.internal.security

import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.http.HttpHeaders
import org.springframework.http.InvalidMediaTypeException
import org.springframework.http.MediaType
import org.springframework.security.web.DefaultRedirectStrategy
import org.springframework.security.web.RedirectStrategy
import org.springframework.security.web.util.UrlUtils
import tools.jackson.databind.json.JsonMapper

/**
 * Where signing out sends the browser: to Keycloak, to end the Keycloak session as well, so the
 * next person at a shared desk must sign in as themselves (guide §8.2). The staff web signs out
 * with a script, which can't follow a redirect to another origin, so a request that asks for JSON
 * gets `{"redirectUrl": …}` to navigate to instead of the redirect itself.
 */
internal class SignOutRedirectStrategy(
    private val mapper: JsonMapper,
) : RedirectStrategy {
    private val redirect = DefaultRedirectStrategy()

    override fun sendRedirect(
        request: HttpServletRequest,
        response: HttpServletResponse,
        url: String,
    ) {
        if (!asksForJson(request)) {
            redirect.sendRedirect(request, response, url)
            return
        }
        response.status = HttpServletResponse.SC_OK
        response.contentType = MediaType.APPLICATION_JSON_VALUE
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store")
        val target = if (UrlUtils.isAbsoluteUrl(url)) url else request.contextPath + url
        mapper.writeValue(response.outputStream, mapOf("redirectUrl" to target))
    }

    private fun asksForJson(request: HttpServletRequest): Boolean =
        try {
            MediaType
                .parseMediaTypes(request.getHeader(HttpHeaders.ACCEPT))
                .any { !it.isWildcardType && it.isCompatibleWith(MediaType.APPLICATION_JSON) }
        } catch (_: InvalidMediaTypeException) {
            false
        }
}

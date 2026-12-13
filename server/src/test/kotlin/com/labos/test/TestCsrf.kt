package com.labos.test

import jakarta.servlet.http.Cookie
import org.springframework.test.web.servlet.request.RequestPostProcessor
import java.util.UUID

/**
 * Sends a CSRF token the way the staff web does: the same value in the XSRF-TOKEN cookie and the
 * X-XSRF-TOKEN header. Tests use this instead of spring-security-test's `csrf()`, which swaps the
 * shared CsrfFilter's token repository for the rest of the run and so hides the cookie the
 * application really sends.
 */
fun csrfToken(): RequestPostProcessor =
    RequestPostProcessor { request ->
        val token = UUID.randomUUID().toString()
        request.setCookies(*request.cookies.orEmpty(), Cookie(CSRF_COOKIE, token))
        request.addHeader(CSRF_HEADER, token)
        request
    }

private const val CSRF_COOKIE = "XSRF-TOKEN"
private const val CSRF_HEADER = "X-XSRF-TOKEN"

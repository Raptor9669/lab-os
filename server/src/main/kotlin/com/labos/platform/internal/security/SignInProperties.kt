package com.labos.platform.internal.security

import org.springframework.boot.context.properties.ConfigurationProperties
import java.net.URI
import java.time.Duration

/** How staff sign in through Keycloak (implementation guide §8.1, §8.2), under `labos.platform.sign-in`. */
@ConfigurationProperties("labos.platform.sign-in")
data class SignInProperties(
    /**
     * The staff realm's issuer, such as `https://auth.example.in/realms/staff`. Keycloak must be on
     * the same site as the staff web, or the SameSite=Strict session cookie won't survive the
     * redirect back from sign-in.
     */
    val issuer: URI,
    val clientId: String,
    val clientSecret: String,
    /** The longest a session lasts, however active (guide §8.2). */
    val maxSessionLifetime: Duration = DEFAULT_MAX_SESSION_LIFETIME,
    /**
     * Whether cookies are marked Secure. Always in production; only a developer's machine on plain
     * http://localhost turns it off, because Safari refuses Secure cookies there.
     */
    val secureCookies: Boolean = true,
) {
    init {
        require(issuer.isAbsolute) { "labos.platform.sign-in.issuer must be an absolute URL" }
        require(!maxSessionLifetime.isNegative && !maxSessionLifetime.isZero) { "max-session-lifetime must be positive" }
    }

    /** The issuer without a trailing slash, the form Keycloak puts in its tokens. */
    val issuerUrl: String get() = issuer.toString().trimEnd('/')

    private companion object {
        val DEFAULT_MAX_SESSION_LIFETIME: Duration = Duration.ofHours(12)
    }
}

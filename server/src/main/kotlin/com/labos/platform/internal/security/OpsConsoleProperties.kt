package com.labos.platform.internal.security

import org.springframework.boot.context.properties.ConfigurationProperties
import java.net.URI
import java.time.Duration

/**
 * The ops console, our own team's app (ADR-035), under `labos.platform.ops-console`: the host it
 * is served on, how operators sign in through the ops realm, and where its built files are.
 */
@ConfigurationProperties("labos.platform.ops-console")
data class OpsConsoleProperties(
    /**
     * The only host that serves the ops console and its API, such as `ops.example.in`. Every other
     * host serves the staff web.
     */
    val host: String,
    /**
     * The ops realm's issuer, such as `https://auth.example.in/realms/ops`. Keycloak must be on the
     * same site as [host], or the SameSite=Strict session cookie won't survive the redirect back
     * from sign-in.
     */
    val issuer: URI,
    val clientId: String,
    val clientSecret: String,
    /** The longest an operator's session lasts, however active. */
    val maxSessionLifetime: Duration = DEFAULT_MAX_SESSION_LIFETIME,
    /** A folder holding the output of `vite build`, such as `file:/app/ops-console/`. */
    val location: String = "classpath:/ops-console/",
) {
    init {
        require(HOST_FORMAT.matches(host)) { "labos.platform.ops-console.host must be a host name, without scheme or port" }
        require(issuer.isAbsolute) { "labos.platform.ops-console.issuer must be an absolute URL" }
        require(!maxSessionLifetime.isNegative && !maxSessionLifetime.isZero) { "max-session-lifetime must be positive" }
        require(location.endsWith("/")) { "labos.platform.ops-console.location must end with /" }
    }

    /** The issuer without a trailing slash, the form Keycloak puts in its tokens. */
    val issuerUrl: String get() = issuer.toString().trimEnd('/')

    private companion object {
        val DEFAULT_MAX_SESSION_LIFETIME: Duration = Duration.ofHours(8)
        val HOST_FORMAT = Regex("^[a-z0-9]([a-z0-9.-]*[a-z0-9])?$")
    }
}

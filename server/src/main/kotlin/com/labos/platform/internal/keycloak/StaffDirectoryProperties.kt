package com.labos.platform.internal.keycloak

import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration

/**
 * The server's own client in the staff realm, under `labos.platform.staff-directory` (implementation
 * guide §8.1). Its service account needs the realm-management roles manage-realm, for
 * organizations, and manage-users, view-users and query-users, for people; nothing else.
 */
@ConfigurationProperties("labos.platform.staff-directory")
data class StaffDirectoryProperties(
    val clientId: String,
    val clientSecret: String,
    /** How long the link in an invitation to set a password works. */
    val invitationLifespan: Duration = Duration.ofHours(DEFAULT_INVITATION_HOURS),
    val connectTimeout: Duration = Duration.ofSeconds(DEFAULT_CONNECT_SECONDS),
    val readTimeout: Duration = Duration.ofSeconds(DEFAULT_READ_SECONDS),
) {
    init {
        require(clientId.isNotBlank() && clientSecret.isNotBlank()) { "labos.platform.staff-directory needs a client ID and secret" }
        listOf(invitationLifespan, connectTimeout, readTimeout).forEach {
            require(!it.isNegative && !it.isZero) { "labos.platform.staff-directory durations must be positive" }
        }
    }

    private companion object {
        const val DEFAULT_INVITATION_HOURS = 72L
        const val DEFAULT_CONNECT_SECONDS = 5L
        const val DEFAULT_READ_SECONDS = 10L
    }
}

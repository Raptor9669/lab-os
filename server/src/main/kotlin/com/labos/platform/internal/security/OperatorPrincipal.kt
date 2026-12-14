package com.labos.platform.internal.security

import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.security.oauth2.core.oidc.user.OidcUser
import java.io.Serializable
import java.time.Instant
import java.util.UUID

/**
 * One of our team, signed in to the ops console (ADR-035). The session store serializes it, so
 * changing its fields needs a new [serialVersionUID].
 */
internal data class OperatorIdentity(
    /** Their account in the ops realm, and their ID as an actor. */
    val operatorId: UUID,
    val displayName: String,
    val signedInAt: Instant,
) : Serializable {
    private companion object {
        private const val serialVersionUID = 1L
    }
}

/** An operator signed in through Keycloak. It stays an [OidcUser], so signing out can end the Keycloak session too. */
internal class OperatorOidcUser(
    val oidcUser: OidcUser,
    val operator: OperatorIdentity,
) : OidcUser by oidcUser,
    Serializable {
    private companion object {
        private const val serialVersionUID = 1L
    }
}

/** The operator signed in for the current request. Endpoints under /ops require one, so one is there. */
internal fun currentOperator(): OperatorIdentity =
    checkNotNull((SecurityContextHolder.getContext().authentication?.principal as? OperatorOidcUser)?.operator) {
        "No operator is signed in"
    }

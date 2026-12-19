package com.labos.platform

import java.io.Serializable
import java.time.Instant
import java.util.UUID

/** What a support session lets our team do in a lab (guide §8.5, ADR-089). */
enum class SupportScope(
    val code: String,
) {
    /** See the lab's screens, never sensitive results, and change nothing. */
    READ_ONLY("read-only"),
    ;

    companion object {
        fun fromCode(code: String): SupportScope = entries.first { it.code == code }
    }
}

/**
 * An active support session: the operator it lets into the current lab, in what scope, until when
 * (ADR-089). The staff web's session store keeps one, so changing its fields needs a new
 * [serialVersionUID].
 */
data class SupportGrant(
    val sessionId: UUID,
    val operatorId: UUID,
    val operatorName: String,
    val scope: SupportScope,
    val endsAt: Instant,
) : Serializable {
    private companion object {
        private const val serialVersionUID = 1L
    }
}

/**
 * Support sessions as the platform checks them, for the module that owns them (`saas`, ADR-089).
 * Both run in the session's tenant, and check no permission: the entry code, or the staff web's
 * session, is the credential.
 */
interface SupportAccess {
    /**
     * Redeems the single-use entry [code] of session [sessionId], if the session is active and the
     * code is the one issued and still good: the grant to run as, once.
     */
    fun enter(
        sessionId: UUID,
        code: String,
    ): SupportGrant?

    /** Session [sessionId], if it is active now: approved, not ended, and before its end time. */
    fun active(sessionId: UUID): SupportGrant?

    companion object {
        /**
         * Where the staff web's host takes an entry link, with the query parameters `tenant`,
         * `session` and `code`.
         */
        const val ENTRY_PATH = "/support/enter"
    }
}

/** The operator signed in to the ops console, for the modules that record who asked for something (ADR-035). */
interface SignedInOperator {
    /** The operator's name, as the ops realm gives it. */
    fun displayName(): String
}

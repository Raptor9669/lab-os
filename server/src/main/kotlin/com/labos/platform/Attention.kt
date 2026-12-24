package com.labos.platform

import java.time.Instant

/** What a staff member may need to act on, each kind found by the module that knows it (ADR-150). */
enum class AttentionKind(
    val code: String,
) {
    /** A breach on the register isn't closed. */
    BREACH_OPEN("breach-open"),

    /** A patient's rights request is near its limit, or past it. */
    RIGHTS_REQUEST_DUE("rights-request-due"),

    /** The staff member's own signing certificate ends soon, or has ended. */
    OWN_CERTIFICATE_ENDING("own-certificate-ending"),

    /** A signatory's signing certificate ends soon, or has ended. */
    CERTIFICATE_ENDING("certificate-ending"),

    /** A client owes more than the limit the lab set for it. */
    CLIENT_OVER_LIMIT("client-over-limit"),

    // What a new lab still has to set up before it can work.
    SET_UP_SITE("set-up-site"),
    SET_UP_NOTICE("set-up-notice"),
    SET_UP_TESTS("set-up-tests"),
    SET_UP_PRICES("set-up-prices"),
    SET_UP_SIGNING("set-up-signing"),
    SET_UP_ESCALATION("set-up-escalation"),
}

/** [count] things of one [kind], the first of them due at [dueAt] if they have a time limit. */
data class AttentionItem(
    val kind: AttentionKind,
    val count: Int,
    val dueAt: Instant? = null,
)

/**
 * What one module has for the current staff member to act on. A module declares one as a bean. It
 * returns only what they may act on themselves, by their permissions and the lab's plan, and never says who
 * a patient is.
 */
fun interface AttentionSource {
    fun items(): List<AttentionItem>
}

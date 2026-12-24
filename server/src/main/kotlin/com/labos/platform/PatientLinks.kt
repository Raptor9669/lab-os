package com.labos.platform

import jakarta.servlet.http.HttpServletRequest
import java.util.UUID

/**
 * The secret in a link the lab gives a patient, such as a consent invitation (ADR-031): a
 * [TenantToken], so it names the lab, holds 128 random bits, and only its [hash] is ever stored.
 * Its string form leaves the secret out.
 */
class PatientLinkToken private constructor(
    private val token: TenantToken,
) {
    val tenantId: TenantId get() = token.tenantId

    /** The token as it appears in the link. */
    val value: String get() = token.value

    /** SHA-256 of the token, in hex: what is stored, and looked up. */
    val hash: String get() = token.hash

    override fun equals(other: Any?): Boolean = other is PatientLinkToken && other.token == token

    override fun hashCode(): Int = token.hashCode()

    override fun toString(): String = "PatientLinkToken(tenantId=$tenantId)"

    companion object {
        const val LENGTH = TenantToken.LENGTH

        /** A new token for a link of [tenantId]'s. */
        fun issue(tenantId: TenantId): PatientLinkToken = PatientLinkToken(TenantToken.issue(tenantId))

        /** The token in a link, or null when [value] can't be one. It says nothing of whether the link is still open. */
        fun parse(value: String): PatientLinkToken? = TenantToken.parse(value)?.let(::PatientLinkToken)
    }
}

/**
 * One kind of link the lab gives patients, whose pages are at `/<prefix>/<token>` (ADR-031). The
 * module that issues the links declares it as a bean; a request for one of its pages then runs for
 * the token's tenant, as the patient [patientFor] names.
 */
interface PatientLinkKind {
    /** The path's first segment, such as `c` for consent invitations. */
    val prefix: String

    /**
     * The patient [token] lets act now, or null when it names no link of this kind, or one that no
     * longer opens. It runs for the token's tenant, outside any transaction.
     */
    fun patientFor(token: PatientLinkToken): UUID?

    companion object {
        val PREFIX_FORMAT = Regex("^[a-z]$")
    }
}

/** The pages patients open from the lab's links (implementation guide §9.1, ADR-013). */
interface PatientPages {
    /** The full address of [token]'s page for links of [kind], to send or show to the patient. */
    fun link(
        kind: PatientLinkKind,
        token: PatientLinkToken,
    ): String

    /** Shows the rest of [request]'s page in [language], an ISO 639 code such as `hi`. */
    fun showIn(
        request: HttpServletRequest,
        language: String,
    )

    /** The address the request came from, as the load balancer saw it (ADR-107), for rate limits. */
    fun clientAddress(request: HttpServletRequest): String
}

/**
 * Marks a controller that serves patient pages (implementation guide §9.1). Its problems are shown
 * as pages in the patient's language, not as problem details: a link that has expired or closed,
 * too many tries, or a failure.
 */
@Target(AnnotationTarget.CLASS)
@Retention(AnnotationRetention.RUNTIME)
@MustBeDocumented
annotation class PatientPage

package com.labos.platform

import jakarta.servlet.http.HttpServletRequest
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.HexFormat
import java.util.UUID

/**
 * The secret in a link the lab gives a patient, such as a consent invitation (ADR-031): the
 * tenant's ID, then 128 random bits, as 43 base64url characters. The tenant comes first so the
 * server can set it before its first query, and row-level security applies as it does for staff.
 * Only [hash] is ever stored. Its string form leaves the secret out.
 */
class PatientLinkToken private constructor(
    val tenantId: TenantId,
    /** The token as it appears in the link. */
    val value: String,
) {
    /** SHA-256 of the token, in hex: what is stored, and looked up. */
    val hash: String get() = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.toByteArray()))

    override fun equals(other: Any?): Boolean = other is PatientLinkToken && other.value == value

    override fun hashCode(): Int = value.hashCode()

    override fun toString(): String = "PatientLinkToken(tenantId=$tenantId)"

    companion object {
        const val LENGTH = 43
        private const val UUID_BYTES = 16
        private const val SECRET_BYTES = 16
        private val FORMAT = Regex("^[A-Za-z0-9_-]{$LENGTH}$")
        private val random = SecureRandom()
        private val encoder = Base64.getUrlEncoder().withoutPadding()
        private val decoder = Base64.getUrlDecoder()

        /** A new token for a link of [tenantId]'s. */
        fun issue(tenantId: TenantId): PatientLinkToken {
            val secret = ByteArray(SECRET_BYTES).also(random::nextBytes)
            val bytes =
                ByteBuffer
                    .allocate(UUID_BYTES + SECRET_BYTES)
                    .putLong(tenantId.value.mostSignificantBits)
                    .putLong(tenantId.value.leastSignificantBits)
                    .put(secret)
                    .array()
            return PatientLinkToken(tenantId, encoder.encodeToString(bytes))
        }

        /** The token in a link, or null when [value] can't be one. It says nothing of whether the link is still open. */
        fun parse(value: String): PatientLinkToken? {
            if (!FORMAT.matches(value)) return null
            val bytes = ByteBuffer.wrap(decoder.decode(value))
            // Decoding ignores the last character's two spare bits; a token is only ever the encoding of its bytes.
            if (encoder.encodeToString(bytes.array()) != value) return null
            return PatientLinkToken(TenantId(UUID(bytes.long, bytes.long)), value)
        }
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

    /** The address the request came from, as the load balancer reports it, for rate limits. */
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

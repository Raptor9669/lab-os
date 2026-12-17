package com.labos.platform

import java.nio.ByteBuffer
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.HexFormat
import java.util.UUID

/**
 * A secret that names its tenant (ADR-031): the tenant's ID, then 128 random bits, as 43
 * base64url characters. The tenant comes first so the server can set it before its first query,
 * and row-level security applies as it does for staff. Only [hash] is ever stored. Its string
 * form leaves the secret out. Patient links (ADR-031) and shared PCs' cookies (ADR-060) are these.
 */
internal class TenantToken private constructor(
    val tenantId: TenantId,
    /** The token as it is sent. */
    val value: String,
) {
    /** SHA-256 of the token, in hex: what is stored, and looked up. */
    val hash: String get() = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.toByteArray()))

    override fun equals(other: Any?): Boolean = other is TenantToken && other.value == value

    override fun hashCode(): Int = value.hashCode()

    override fun toString(): String = "TenantToken(tenantId=$tenantId)"

    companion object {
        const val LENGTH = 43
        private const val UUID_BYTES = 16
        private const val SECRET_BYTES = 16
        private val FORMAT = Regex("^[A-Za-z0-9_-]{$LENGTH}$")
        private val random = SecureRandom()
        private val encoder = Base64.getUrlEncoder().withoutPadding()
        private val decoder = Base64.getUrlDecoder()

        /** A new token of [tenantId]'s. */
        fun issue(tenantId: TenantId): TenantToken {
            val secret = ByteArray(SECRET_BYTES).also(random::nextBytes)
            val bytes =
                ByteBuffer
                    .allocate(UUID_BYTES + SECRET_BYTES)
                    .putLong(tenantId.value.mostSignificantBits)
                    .putLong(tenantId.value.leastSignificantBits)
                    .put(secret)
                    .array()
            return TenantToken(tenantId, encoder.encodeToString(bytes))
        }

        /** The token [value] is, or null when it can't be one. It says nothing of whether anything still accepts it. */
        fun parse(value: String): TenantToken? {
            if (!FORMAT.matches(value)) return null
            val bytes = ByteBuffer.wrap(decoder.decode(value))
            // Decoding ignores the last character's two spare bits; a token is only ever the encoding of its bytes.
            if (encoder.encodeToString(bytes.array()) != value) return null
            return TenantToken(TenantId(UUID(bytes.long, bytes.long)), value)
        }
    }
}

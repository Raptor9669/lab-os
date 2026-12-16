package com.labos.platform

import java.nio.ByteBuffer
import java.util.Base64
import java.util.UUID

/**
 * One kind of page anyone may open with no sign-in, at `/<prefix>/<reference>`, such as a signed
 * report's verification page (implementation guide §10.6, ADR-048). The reference starts with the
 * tenant's ID, as a patient link's token does ([TenantReference]), so the request runs for that
 * tenant and row-level security applies as for staff; it runs as no one. The module serving the
 * pages declares the kind as a bean.
 *
 * Its pages are stateless, set no cookie, and may load scripts from the server itself; they post no forms.
 */
interface PublicPageKind {
    /** The path's first segment, one letter, such as `r` for report verification. */
    val prefix: String
}

/**
 * A reference that leads with a tenant's ID: 32 bytes as 43 base64url characters, the tenant's ID
 * first, then 16 bytes of the module's own, such as a report version's ID (ADR-048).
 */
object TenantReference {
    const val LENGTH = 43
    private const val UUID_BYTES = 16
    private val FORMAT = Regex("^[A-Za-z0-9_-]{$LENGTH}$")
    private val encoder = Base64.getUrlEncoder().withoutPadding()
    private val decoder = Base64.getUrlDecoder()

    /** [tenantId] and [id] as a reference. */
    fun of(
        tenantId: TenantId,
        id: UUID,
    ): String =
        encoder.encodeToString(
            ByteBuffer
                .allocate(UUID_BYTES * 2)
                .putLong(tenantId.value.mostSignificantBits)
                .putLong(tenantId.value.leastSignificantBits)
                .putLong(id.mostSignificantBits)
                .putLong(id.leastSignificantBits)
                .array(),
        )

    /** The tenant and the module's ID [value] names, or null when it can't be a reference. */
    fun parse(value: String): Pair<TenantId, UUID>? {
        if (!FORMAT.matches(value)) return null
        val bytes = ByteBuffer.wrap(decoder.decode(value))
        // Decoding ignores the last character's spare bits; a reference is only ever the encoding of its bytes.
        if (encoder.encodeToString(bytes.array()) != value) return null
        return TenantId(UUID(bytes.long, bytes.long)) to UUID(bytes.long, bytes.long)
    }
}

package com.labos.platform.internal.audit

import org.erdtman.jcs.JsonCanonicalizer
import tools.jackson.databind.json.JsonMapper
import java.security.MessageDigest
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.UUID

/**
 * The content of one sealed audit event, exactly as the chain hashes it.
 *
 * This is chain format 1 (implementation guide §6.6). The tenant export documents it, so a lab or
 * an auditor can verify the chain without Lab OS. Changing it needs an ADR and a new format
 * version.
 */
internal data class SealedEventContent(
    val id: UUID,
    val tenantId: UUID,
    val seq: Long,
    val occurredAt: Instant,
    val actorType: String,
    val actorId: UUID?,
    val purpose: String?,
    val action: String,
    val entityType: String,
    val entityId: UUID?,
    val siteId: UUID?,
    val deviceId: UUID?,
    /** The event's detail as stored: a JSON object. */
    val detailJson: String,
)

/**
 * Computes chain hashes: `hash = SHA-256(prev_hash || canonical JSON)`, where the canonical JSON
 * follows RFC 8785 (JCS) and the first event of a chain has no previous hash.
 */
internal class AuditHashing(
    private val mapper: JsonMapper,
) {
    fun canonicalJson(event: SealedEventContent): ByteArray {
        val node =
            mapper.createObjectNode().apply {
                put("id", event.id.toString())
                put("tenantId", event.tenantId.toString())
                put("seq", event.seq)
                put("occurredAt", TIMESTAMP.format(event.occurredAt))
                put("actorType", event.actorType)
                put("actorId", event.actorId?.toString())
                put("purpose", event.purpose)
                put("action", event.action)
                put("entityType", event.entityType)
                put("entityId", event.entityId?.toString())
                put("siteId", event.siteId?.toString())
                put("deviceId", event.deviceId?.toString())
                set("detail", mapper.readTree(event.detailJson))
            }
        return JsonCanonicalizer(mapper.writeValueAsString(node)).encodedUTF8
    }

    fun chainHash(
        previousHash: ByteArray?,
        event: SealedEventContent,
    ): ByteArray {
        val digest = MessageDigest.getInstance("SHA-256")
        previousHash?.let(digest::update)
        digest.update(canonicalJson(event))
        return digest.digest()
    }

    private companion object {
        /** UTC with exactly six fractional digits: the precision PostgreSQL stores. */
        val TIMESTAMP: DateTimeFormatter =
            DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss.SSSSSS'Z'").withZone(ZoneOffset.UTC)
    }
}

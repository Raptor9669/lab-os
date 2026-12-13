package com.labos.platform

import java.util.UUID

/**
 * Records compliance-relevant actions in the tenant's hash-chained audit trail (implementation
 * guide §6.6; plan §4.8 "evidence by default").
 *
 * Call it from the use case, inside the same transaction as the change, so the event exists
 * exactly when the change does. The actor, site and device come from [ActorContext], and the
 * tenant from [TenantContext].
 */
interface AuditLog {
    fun record(entry: AuditEntry)
}

/**
 * One audit event.
 *
 * [detail] carries IDs and hashes only, never clinical values or patient details. Values may be
 * strings, UUIDs, numbers, booleans, enums or null; to tie the event to a record's content, put a
 * SHA-256 of the record in it.
 */
data class AuditEntry(
    /** What happened, `<module>.<entity>.<past-tense verb>`, for example `identity.patient.registered`. */
    val action: String,
    /** The kind of record, `<module>.<entity>`. */
    val entityType: String,
    val entityId: UUID?,
    val purpose: Purpose?,
    val detail: Map<String, Any?> = emptyMap(),
) {
    init {
        require(ACTION_FORMAT.matches(action)) { "Audit actions are <module>.<entity>.<verb>: $action" }
        require(ENTITY_FORMAT.matches(entityType)) { "Audit entity types are <module>.<entity>: $entityType" }
        detail.forEach { (key, value) ->
            require(value == null || value is Enum<*> || ALLOWED_VALUE_TYPES.any { it.isInstance(value) }) {
                "Audit detail '$key' must be an ID, hash, number, boolean or enum, not ${value?.javaClass?.simpleName}"
            }
        }
    }

    private companion object {
        val ACTION_FORMAT = Regex("^[a-z][a-z0-9-]*(\\.[a-z][a-z0-9-]*){2,}$")
        val ENTITY_FORMAT = Regex("^[a-z][a-z0-9-]*(\\.[a-z][a-z0-9-]*)+$")
        val ALLOWED_VALUE_TYPES =
            setOf(String::class, UUID::class, Int::class, Long::class, Boolean::class)
    }
}

package com.labos.platform

import java.time.Instant
import java.util.UUID

/**
 * What the audit trail holds of one record, for the module that owns it to show as evidence
 * (ADR-118). It checks no permission of its own: the use case calling it has checked its own.
 */
interface AuditHistory {
    /** The events of [entityId], a record of kind [entityType] as [AuditEntry] names it, the first first. */
    fun of(
        entityType: String,
        entityId: UUID,
    ): AuditedRecord
}

/** A record's audit events, and the daily anchor in write-once storage that covers them, once there is one. */
data class AuditedRecord(
    val events: List<AuditedEvent>,
    /** The first anchor at or after the newest of [events]; null while one of them is still to be anchored. */
    val anchor: ChainAnchor?,
)

data class AuditedEvent(
    val occurredAt: Instant,
    val action: String,
    /** Null for what the system or a device did. */
    val actor: UserId?,
    /** Its place in the lab's chain; null for the few seconds until it is sealed. */
    val seal: Seal?,
) {
    /** [hash] in lower-case hex, and whether the event still hashes to it. */
    data class Seal(
        val seq: Long,
        val hash: String,
        val intact: Boolean,
    )
}

/** The head of the lab's audit chain as it was written to write-once storage. */
data class ChainAnchor(
    val seq: Long,
    val hash: String,
    val anchoredAt: Instant,
)

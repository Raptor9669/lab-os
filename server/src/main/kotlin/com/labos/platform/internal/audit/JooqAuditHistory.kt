package com.labos.platform.internal.audit

import com.labos.platform.AuditHistory
import com.labos.platform.AuditedEvent
import com.labos.platform.AuditedRecord
import com.labos.platform.ChainAnchor
import com.labos.platform.UserId
import com.labos.platform.internal.db.jooq.Tables.AUDIT_ANCHOR
import com.labos.platform.internal.db.jooq.Tables.AUDIT_EVENT
import com.labos.platform.internal.db.jooq.tables.records.AuditEventRecord
import org.jooq.DSLContext
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.util.HexFormat
import java.util.UUID

/** Reads a record's events from the current tenant's audit chain, checking each against its own hash (ADR-118). */
@Service
internal class JooqAuditHistory(
    private val dsl: DSLContext,
    private val hashing: AuditHashing,
) : AuditHistory {
    @Transactional(readOnly = true)
    override fun of(
        entityType: String,
        entityId: UUID,
    ): AuditedRecord {
        val events =
            dsl
                .selectFrom(AUDIT_EVENT)
                .where(AUDIT_EVENT.ENTITY_TYPE.eq(entityType))
                .and(AUDIT_EVENT.ENTITY_ID.eq(entityId))
                .orderBy(AUDIT_EVENT.OCCURRED_AT, AUDIT_EVENT.ID)
                .fetch()
        val sealed = events.isNotEmpty() && events.all { it.seq != null }
        return AuditedRecord(events.map(::toEvent), if (sealed) anchorCovering(events.maxOf { checkNotNull(it.seq) }) else null)
    }

    private fun anchorCovering(seq: Long): ChainAnchor? =
        dsl
            .selectFrom(AUDIT_ANCHOR)
            .where(AUDIT_ANCHOR.SEQ.ge(seq))
            .orderBy(AUDIT_ANCHOR.SEQ)
            .limit(1)
            .fetchOne()
            ?.let { ChainAnchor(it.seq, hex(it.hash), it.anchoredAt.toInstant()) }

    private fun toEvent(record: AuditEventRecord): AuditedEvent =
        AuditedEvent(
            occurredAt = record.occurredAt.toInstant(),
            action = record.action,
            actor = record.actorId?.takeIf { record.actorType == STAFF }?.let(::UserId),
            seal =
                record.seq?.let { seq ->
                    val intact = hashing.chainHash(record.prevHash, record.content(seq)).contentEquals(record.hash)
                    AuditedEvent.Seal(seq, hex(checkNotNull(record.hash)), intact)
                },
        )

    private fun hex(bytes: ByteArray): String = HexFormat.of().formatHex(bytes)

    private companion object {
        const val STAFF = "user"
    }
}

package com.labos.platform.internal.audit

import com.labos.platform.TenantContext
import com.labos.platform.atUtc
import com.labos.platform.internal.db.jooq.Tables.AUDIT_CHAIN
import com.labos.platform.internal.db.jooq.Tables.AUDIT_EVENT
import com.labos.platform.internal.db.jooq.tables.records.AuditEventRecord
import com.labos.platform.nowMicros
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/** Seals the current tenant's unsealed audit events into its hash chain (implementation guide §6.6). */
@Service
internal class AuditSealer(
    private val dsl: DSLContext,
    private val clock: Clock,
    private val hashing: AuditHashing,
    private val properties: AuditProperties,
) {
    /**
     * Seals up to one batch of the oldest unsealed events, in ID order, and returns how many it
     * sealed. A transaction-scoped advisory lock per tenant means two servers never seal the
     * same tenant's chain at once.
     */
    @Transactional
    fun sealNextBatch(): Int {
        val tenantId = TenantContext.current().value
        dsl
            .select(DSL.field("pg_advisory_xact_lock(hashtextextended({0}, 0))", Any::class.java, "audit-chain:$tenantId"))
            .fetch()

        val head = dsl.selectFrom(AUDIT_CHAIN).fetchOne()
        val events =
            dsl
                .selectFrom(AUDIT_EVENT)
                .where(AUDIT_EVENT.SEQ.isNull)
                .orderBy(AUDIT_EVENT.ID)
                .limit(properties.sealingBatchSize)
                .forUpdate()
                .fetch()
        if (events.isEmpty()) return 0

        var seq = head?.lastSeq ?: 0L
        var previousHash: ByteArray? = head?.lastHash
        val updates =
            events.map { event ->
                seq += 1
                val hash = hashing.chainHash(previousHash, event.content(seq))
                val update =
                    dsl
                        .update(AUDIT_EVENT)
                        .set(AUDIT_EVENT.SEQ, seq)
                        .set(AUDIT_EVENT.PREV_HASH, previousHash)
                        .set(AUDIT_EVENT.HASH, hash)
                        .where(AUDIT_EVENT.ID.eq(event.id))
                previousHash = hash
                update
            }
        dsl.batch(updates).execute()

        val sealedAt = clock.nowMicros().atUtc()
        dsl
            .insertInto(AUDIT_CHAIN)
            .set(AUDIT_CHAIN.TENANT_ID, tenantId)
            .set(AUDIT_CHAIN.LAST_SEQ, seq)
            .set(AUDIT_CHAIN.LAST_HASH, previousHash)
            .set(AUDIT_CHAIN.SEALED_AT, sealedAt)
            .onConflict(AUDIT_CHAIN.TENANT_ID)
            .doUpdate()
            .set(AUDIT_CHAIN.LAST_SEQ, seq)
            .set(AUDIT_CHAIN.LAST_HASH, previousHash)
            .set(AUDIT_CHAIN.SEALED_AT, sealedAt)
            .execute()
        return events.size
    }
}

/** The event's content as the chain hashes it, at the sequence number it is being given. */
internal fun AuditEventRecord.content(seq: Long): SealedEventContent =
    SealedEventContent(
        id = id,
        tenantId = tenantId,
        seq = seq,
        occurredAt = occurredAt.toInstant(),
        actorType = actorType,
        actorId = actorId,
        purpose = purpose,
        action = action,
        entityType = entityType,
        entityId = entityId,
        siteId = siteId,
        deviceId = deviceId,
        detailJson = detail.data(),
    )

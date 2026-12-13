package com.labos.platform.internal.audit

import com.labos.platform.Ids
import com.labos.platform.TenantContext
import com.labos.platform.atUtc
import com.labos.platform.internal.db.jooq.Tables.AUDIT_ANCHOR
import com.labos.platform.internal.db.jooq.Tables.AUDIT_CHAIN
import com.labos.platform.nowMicros
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/** Writes the current tenant's chain head to write-once storage (implementation guide §6.6). */
@Service
internal class AuditAnchoring(
    private val dsl: DSLContext,
    private val clock: Clock,
    private val store: AuditAnchorStore,
) {
    /**
     * Anchors the chain head if it has moved since the last anchor, and returns the anchored
     * sequence number, or null if there was nothing new. Writing to the store is idempotent, so a
     * rolled-back transaction leaves nothing that the next run can't repeat.
     */
    @Transactional
    fun anchorChainHead(): Long? {
        val head = dsl.selectFrom(AUDIT_CHAIN).fetchOne() ?: return null
        val lastAnchored = dsl.select(DSL.max(AUDIT_ANCHOR.SEQ)).from(AUDIT_ANCHOR).fetchOne()?.value1()
        if (lastAnchored != null && lastAnchored >= head.lastSeq) return null

        val anchor = AuditAnchor(TenantContext.current().value, head.lastSeq, head.lastHash, clock.nowMicros())
        val location = store.write(anchor)
        dsl
            .insertInto(AUDIT_ANCHOR)
            .set(AUDIT_ANCHOR.ID, Ids.new())
            .set(AUDIT_ANCHOR.TENANT_ID, anchor.tenantId)
            .set(AUDIT_ANCHOR.SEQ, anchor.seq)
            .set(AUDIT_ANCHOR.HASH, anchor.hash)
            .set(AUDIT_ANCHOR.ANCHORED_AT, anchor.anchoredAt.atUtc())
            .set(AUDIT_ANCHOR.LOCATION, location)
            .execute()
        return anchor.seq
    }
}

package com.labos.platform.internal.audit

import com.labos.platform.ActorContext
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.Ids
import com.labos.platform.TenantContext
import com.labos.platform.atUtc
import com.labos.platform.internal.db.jooq.Tables.AUDIT_EVENT
import com.labos.platform.nowMicros
import org.jooq.DSLContext
import org.jooq.JSONB
import org.springframework.stereotype.Component
import org.springframework.transaction.support.TransactionSynchronizationManager
import tools.jackson.databind.json.JsonMapper
import java.time.Clock

/** Writes audit events in the caller's transaction; the sealing job chains them later. */
@Component
internal class JooqAuditLog(
    private val dsl: DSLContext,
    private val clock: Clock,
    private val mapper: JsonMapper,
) : AuditLog {
    override fun record(entry: AuditEntry) {
        check(TransactionSynchronizationManager.isActualTransactionActive()) {
            "Record audit events inside the use case's transaction, so they commit with the change"
        }
        val actor = ActorContext.current()
        dsl
            .insertInto(AUDIT_EVENT)
            .set(AUDIT_EVENT.ID, Ids.new())
            .set(AUDIT_EVENT.TENANT_ID, TenantContext.current().value)
            .set(AUDIT_EVENT.OCCURRED_AT, clock.nowMicros().atUtc())
            .set(AUDIT_EVENT.ACTOR_TYPE, actor.type.code)
            .set(AUDIT_EVENT.ACTOR_ID, actor.id)
            .set(AUDIT_EVENT.PURPOSE, entry.purpose?.code)
            .set(AUDIT_EVENT.ACTION, entry.action)
            .set(AUDIT_EVENT.ENTITY_TYPE, entry.entityType)
            .set(AUDIT_EVENT.ENTITY_ID, entry.entityId)
            .set(AUDIT_EVENT.SITE_ID, actor.siteId?.value)
            .set(AUDIT_EVENT.DEVICE_ID, actor.deviceId?.value)
            .set(AUDIT_EVENT.DETAIL, JSONB.valueOf(mapper.writeValueAsString(entry.detail.toSortedMap())))
            .execute()
    }
}

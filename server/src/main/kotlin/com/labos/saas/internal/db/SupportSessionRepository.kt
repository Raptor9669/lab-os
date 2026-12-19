package com.labos.saas.internal.db

import com.labos.platform.SupportScope
import com.labos.platform.TenantContext
import com.labos.platform.UserId
import com.labos.platform.atUtc
import com.labos.saas.internal.db.jooq.Tables.SUPPORT_SESSION
import com.labos.saas.internal.db.jooq.tables.records.SupportSessionRecord
import com.labos.saas.internal.domain.EndedBy
import com.labos.saas.internal.domain.SupportSession
import com.labos.saas.internal.domain.SupportStatus
import org.jooq.DSLContext
import org.springframework.stereotype.Repository
import java.time.Instant
import java.util.UUID

/** The current lab's support sessions (ADR-089). */
@Repository
internal class SupportSessionRepository(
    private val dsl: DSLContext,
) {
    fun insert(session: SupportSession) {
        dsl
            .insertInto(SUPPORT_SESSION)
            .set(SUPPORT_SESSION.ID, session.id)
            .set(SUPPORT_SESSION.TENANT_ID, TenantContext.current().value)
            .set(SUPPORT_SESSION.OPERATOR_ID, session.operatorId)
            .set(SUPPORT_SESSION.OPERATOR_NAME, session.operatorName)
            .set(SUPPORT_SESSION.SCOPE, session.scope.code)
            .set(SUPPORT_SESSION.REASON, session.reason)
            .set(SUPPORT_SESSION.MINUTES, session.minutes)
            .set(SUPPORT_SESSION.REQUESTED_AT, session.requestedAt.atUtc())
            .set(SUPPORT_SESSION.STATUS, session.status.code)
            .execute()
    }

    fun find(id: UUID): SupportSession? = dsl.selectFrom(SUPPORT_SESSION).where(SUPPORT_SESSION.ID.eq(id)).fetchOne()?.let(::toSession)

    /** Session [id], held still until the transaction ends. */
    fun lockAndFind(id: UUID): SupportSession? =
        dsl
            .selectFrom(SUPPORT_SESSION)
            .where(SUPPORT_SESSION.ID.eq(id))
            .forUpdate()
            .fetchOne()
            ?.let(::toSession)

    /** The latest [limit] sessions, the newest request first. */
    fun latest(limit: Int): List<SupportSession> =
        dsl
            .selectFrom(SUPPORT_SESSION)
            .orderBy(SUPPORT_SESSION.REQUESTED_AT.desc(), SUPPORT_SESSION.ID)
            .limit(limit)
            .fetch()
            .map(::toSession)

    /** Records how [session] was decided or ended, as its fields now say. */
    fun update(session: SupportSession) {
        dsl
            .update(SUPPORT_SESSION)
            .set(SUPPORT_SESSION.STATUS, session.status.code)
            .set(SUPPORT_SESSION.DECIDED_AT, session.decidedAt?.atUtc())
            .set(SUPPORT_SESSION.DECIDED_BY, session.decidedBy?.value)
            .set(SUPPORT_SESSION.ENDS_AT, session.endsAt?.atUtc())
            .set(SUPPORT_SESSION.ENDED_AT, session.endedAt?.atUtc())
            .set(SUPPORT_SESSION.ENDED_BY_TYPE, session.endedByType?.code)
            .set(SUPPORT_SESSION.ENDED_BY, session.endedBy)
            .where(SUPPORT_SESSION.ID.eq(session.id))
            .execute()
    }

    /** Keeps the hash of [id]'s new entry code, good until [expiresAt], in place of any before it. */
    fun issueEntry(
        id: UUID,
        hash: ByteArray,
        expiresAt: Instant,
    ) {
        dsl
            .update(SUPPORT_SESSION)
            .set(SUPPORT_SESSION.ENTRY_HASH, hash)
            .set(SUPPORT_SESSION.ENTRY_EXPIRES_AT, expiresAt.atUtc())
            .where(SUPPORT_SESSION.ID.eq(id))
            .execute()
    }

    /** [id]'s entry code hash and when it expires, if one is outstanding. */
    fun entry(id: UUID): Pair<ByteArray, Instant>? =
        dsl
            .select(SUPPORT_SESSION.ENTRY_HASH, SUPPORT_SESSION.ENTRY_EXPIRES_AT)
            .from(SUPPORT_SESSION)
            .where(SUPPORT_SESSION.ID.eq(id), SUPPORT_SESSION.ENTRY_HASH.isNotNull)
            .fetchOne()
            ?.let { checkNotNull(it.value1()) to checkNotNull(it.value2()).toInstant() }

    /** Clears [id]'s entry code, once used. */
    fun clearEntry(id: UUID) {
        dsl
            .update(SUPPORT_SESSION)
            .setNull(SUPPORT_SESSION.ENTRY_HASH)
            .setNull(SUPPORT_SESSION.ENTRY_EXPIRES_AT)
            .where(SUPPORT_SESSION.ID.eq(id))
            .execute()
    }

    private fun toSession(record: SupportSessionRecord): SupportSession =
        SupportSession(
            id = record.id,
            operatorId = record.operatorId,
            operatorName = record.operatorName,
            scope = SupportScope.fromCode(record.scope),
            reason = record.reason,
            minutes = record.minutes,
            requestedAt = record.requestedAt.toInstant(),
            status = SupportStatus.fromCode(record.status),
            decidedAt = record.decidedAt?.toInstant(),
            decidedBy = record.decidedBy?.let(::UserId),
            endsAt = record.endsAt?.toInstant(),
            endedAt = record.endedAt?.toInstant(),
            endedByType = record.endedByType?.let(EndedBy::fromCode),
            endedBy = record.endedBy,
        )
}

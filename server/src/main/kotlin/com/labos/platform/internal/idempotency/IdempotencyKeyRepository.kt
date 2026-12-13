package com.labos.platform.internal.idempotency

import com.labos.platform.TenantContext
import com.labos.platform.internal.db.jooq.Tables.IDEMPOTENCY_KEY
import com.labos.platform.internal.db.jooq.tables.records.IdempotencyKeyRecord
import org.jooq.DSLContext
import org.jooq.JSONB
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime
import java.util.UUID

/** Idempotency keys of the current tenant. Row-level security limits every query to that tenant. */
@Repository
internal class IdempotencyKeyRepository(
    private val dsl: DSLContext,
) {
    /**
     * Takes the key's lock for the rest of the transaction. Returns false at once, without waiting,
     * when another request with the same key holds it.
     */
    fun tryLock(key: UUID): Boolean =
        dsl
            .select(DSL.field("pg_try_advisory_xact_lock(hashtextextended({0}, 0))", Boolean::class.java, lockName(key)))
            .fetchSingle()
            .value1() == true

    fun find(key: UUID): IdempotencyKeyRecord? =
        dsl.selectFrom(IDEMPOTENCY_KEY).where(IDEMPOTENCY_KEY.IDEMPOTENCY_KEY_.eq(key)).fetchOne()

    fun insert(
        key: UUID,
        operation: String,
        requestHash: ByteArray,
        responseStatus: Int,
        responseBody: String,
        at: OffsetDateTime,
        expiresAt: OffsetDateTime,
    ) {
        dsl
            .insertInto(IDEMPOTENCY_KEY)
            .set(IDEMPOTENCY_KEY.TENANT_ID, TenantContext.current().value)
            .set(IDEMPOTENCY_KEY.IDEMPOTENCY_KEY_, key)
            .set(IDEMPOTENCY_KEY.OPERATION, operation)
            .set(IDEMPOTENCY_KEY.REQUEST_HASH, requestHash)
            .set(IDEMPOTENCY_KEY.RESPONSE_STATUS, responseStatus)
            .set(IDEMPOTENCY_KEY.RESPONSE_BODY, JSONB.jsonb(responseBody))
            .set(IDEMPOTENCY_KEY.CREATED_AT, at)
            .set(IDEMPOTENCY_KEY.EXPIRES_AT, expiresAt)
            .execute()
    }

    fun delete(key: UUID) {
        dsl.deleteFrom(IDEMPOTENCY_KEY).where(IDEMPOTENCY_KEY.IDEMPOTENCY_KEY_.eq(key)).execute()
    }

    fun deleteExpired(now: OffsetDateTime): Int = dsl.deleteFrom(IDEMPOTENCY_KEY).where(IDEMPOTENCY_KEY.EXPIRES_AT.le(now)).execute()

    /** Locks are per database, so the name includes the tenant. */
    private fun lockName(key: UUID): String = "idempotency:${TenantContext.current()}:$key"
}

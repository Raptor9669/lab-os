package com.labos.platform.internal.db

import com.labos.platform.TenantContext
import com.labos.platform.UserId
import com.labos.platform.atUtc
import com.labos.platform.internal.db.jooq.Tables.LEGAL_HOLD
import com.labos.platform.internal.db.jooq.Tables.RETENTION_RUN
import com.labos.platform.internal.db.jooq.Tables.RETENTION_RUN_KIND
import com.labos.platform.internal.db.jooq.tables.records.LegalHoldRecord
import com.labos.platform.internal.retention.HeldRecords
import com.labos.platform.internal.retention.LegalHold
import com.labos.platform.internal.retention.RetentionRun
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import java.time.Instant
import java.util.UUID

/** The current lab's legal holds (ADR-115), which are only ever placed and released. */
@Repository
internal class LegalHoldRepository(
    private val dsl: DSLContext,
) {
    /**
     * Until the transaction ends, keeps holds and deletions apart: a hold being placed waits for
     * the batch being deleted, and the next batch sees the hold.
     */
    fun lock() {
        dsl
            .select(
                DSL.field(
                    "pg_advisory_xact_lock(hashtextextended({0}, 0))",
                    Any::class.java,
                    "platform.legal-holds:${TenantContext.current()}",
                ),
            ).fetch()
    }

    fun insert(hold: LegalHold) {
        dsl
            .insertInto(LEGAL_HOLD)
            .set(LEGAL_HOLD.ID, hold.id)
            .set(LEGAL_HOLD.TENANT_ID, TenantContext.current().value)
            .set(LEGAL_HOLD.PATIENT_ID, hold.patientId)
            .set(LEGAL_HOLD.SCHEDULE_KEY, hold.scheduleKey)
            .set(LEGAL_HOLD.REASON, hold.reason)
            .set(LEGAL_HOLD.REFERENCE, hold.reference)
            .set(LEGAL_HOLD.PLACED_AT, hold.placedAt.atUtc())
            .set(LEGAL_HOLD.PLACED_BY, hold.placedBy.value)
            .execute()
    }

    fun findForUpdate(id: UUID): LegalHold? =
        dsl
            .selectFrom(LEGAL_HOLD)
            .where(LEGAL_HOLD.ID.eq(id))
            .forUpdate()
            .fetchOne()
            ?.let(::toHold)

    fun release(
        id: UUID,
        release: LegalHold.Release,
    ) {
        dsl
            .update(LEGAL_HOLD)
            .set(LEGAL_HOLD.RELEASED_AT, release.at.atUtc())
            .set(LEGAL_HOLD.RELEASED_BY, release.by.value)
            .set(LEGAL_HOLD.RELEASE_REASON, release.reason)
            .where(LEGAL_HOLD.ID.eq(id))
            .execute()
    }

    /** Every hold: those in force first, then the newest. */
    fun all(): List<LegalHold> =
        dsl
            .selectFrom(LEGAL_HOLD)
            .orderBy(LEGAL_HOLD.RELEASED_AT.isNotNull, LEGAL_HOLD.PLACED_AT.desc(), LEGAL_HOLD.ID)
            .fetch()
            .map(::toHold)

    fun inForce(): HeldRecords {
        val holds = dsl.selectFrom(LEGAL_HOLD).where(LEGAL_HOLD.RELEASED_AT.isNull).fetch()
        return HeldRecords(
            patients = holds.mapNotNull { it.patientId }.toSet(),
            scheduleKeys = holds.mapNotNull { it.scheduleKey }.toSet(),
        )
    }

    private fun toHold(record: LegalHoldRecord): LegalHold =
        LegalHold(
            id = record.id,
            patientId = record.patientId,
            scheduleKey = record.scheduleKey,
            reason = record.reason,
            reference = record.reference,
            placedAt = record.placedAt.toInstant(),
            placedBy = UserId(record.placedBy),
            release =
                record.releasedAt?.let {
                    LegalHold.Release(
                        it.toInstant(),
                        UserId(checkNotNull(record.releasedBy)),
                        checkNotNull(record.releaseReason),
                    )
                },
        )
}

/** What each run of the retention engine found (ADR-115). */
@Repository
internal class RetentionRunRepository(
    private val dsl: DSLContext,
) {
    fun insert(run: RetentionRun) {
        val tenant = TenantContext.current().value
        dsl
            .insertInto(RETENTION_RUN)
            .set(RETENTION_RUN.ID, run.id)
            .set(RETENTION_RUN.TENANT_ID, tenant)
            .set(RETENTION_RUN.STARTED_AT, run.startedAt.atUtc())
            .set(RETENTION_RUN.FINISHED_AT, run.finishedAt.atUtc())
            .set(RETENTION_RUN.DELETING, run.deleting)
            .execute()
        run.kinds.forEach { kind ->
            dsl
                .insertInto(RETENTION_RUN_KIND)
                .set(RETENTION_RUN_KIND.TENANT_ID, tenant)
                .set(RETENTION_RUN_KIND.RUN_ID, run.id)
                .set(RETENTION_RUN_KIND.RECORD_KIND, kind.kind)
                .set(RETENTION_RUN_KIND.SCHEDULE_KEY, kind.scheduleKey)
                .set(RETENTION_RUN_KIND.CONFIRMED, kind.confirmed)
                .set(RETENTION_RUN_KIND.PAST_PERIOD, kind.pastPeriod)
                .set(RETENTION_RUN_KIND.HELD, kind.held)
                .set(RETENTION_RUN_KIND.DELETED, kind.deleted)
                .execute()
        }
    }

    fun latest(): RetentionRun? =
        dsl
            .selectFrom(RETENTION_RUN)
            .orderBy(RETENTION_RUN.STARTED_AT.desc(), RETENTION_RUN.ID.desc())
            .limit(1)
            .fetchOne()
            ?.let { run ->
                RetentionRun(
                    id = run.id,
                    startedAt = run.startedAt.toInstant(),
                    finishedAt = run.finishedAt.toInstant(),
                    deleting = run.deleting,
                    kinds =
                        dsl
                            .selectFrom(RETENTION_RUN_KIND)
                            .where(RETENTION_RUN_KIND.RUN_ID.eq(run.id))
                            .orderBy(RETENTION_RUN_KIND.RECORD_KIND)
                            .fetch()
                            .map {
                                RetentionRun.Kind(it.recordKind, it.scheduleKey, it.confirmed, it.pastPeriod, it.held, it.deleted)
                            },
                )
            }

    /** Switches the transaction to the only role that may delete records; it ends with the transaction. */
    fun <T> asRetentionRole(work: () -> T): T {
        dsl.execute("set local role labos_retention")
        val result = work()
        dsl.execute("reset role")
        return result
    }
}

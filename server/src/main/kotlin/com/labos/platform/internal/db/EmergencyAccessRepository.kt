package com.labos.platform.internal.db

import com.labos.platform.RestrictedKind
import com.labos.platform.SiteId
import com.labos.platform.TenantContext
import com.labos.platform.UserId
import com.labos.platform.atUtc
import com.labos.platform.internal.app.EmergencyAccessRecord
import com.labos.platform.internal.db.jooq.Tables.EMERGENCY_ACCESS
import org.jooq.DSLContext
import org.springframework.stereotype.Repository
import java.time.Instant
import java.util.UUID
import com.labos.platform.internal.db.jooq.tables.records.EmergencyAccessRecord as Row

/** The current lab's emergency accesses (ADR-116), which are only ever opened and reviewed. */
@Repository
internal class EmergencyAccessRepository(
    private val dsl: DSLContext,
) {
    fun insert(access: EmergencyAccessRecord) {
        dsl
            .insertInto(EMERGENCY_ACCESS)
            .set(EMERGENCY_ACCESS.ID, access.id)
            .set(EMERGENCY_ACCESS.TENANT_ID, TenantContext.current().value)
            .set(EMERGENCY_ACCESS.SITE_ID, access.siteId.value)
            .set(EMERGENCY_ACCESS.OPENED_BY, access.openedBy.value)
            .set(EMERGENCY_ACCESS.RECORD_KIND, access.kind.code)
            .set(EMERGENCY_ACCESS.RECORD_ID, access.recordId)
            .set(EMERGENCY_ACCESS.VISIT_NUMBER, access.visitNumber)
            .set(EMERGENCY_ACCESS.REASON, access.reason)
            .set(EMERGENCY_ACCESS.OPENED_AT, access.openedAt.atUtc())
            .set(EMERGENCY_ACCESS.EXPIRES_AT, access.expiresAt.atUtc())
            .execute()
    }

    /** [user]'s access to the record that is still open at [at], the one that ends last. */
    fun open(
        user: UserId,
        kind: RestrictedKind,
        record: UUID,
        at: Instant,
    ): UUID? =
        dsl
            .select(EMERGENCY_ACCESS.ID)
            .from(EMERGENCY_ACCESS)
            .where(EMERGENCY_ACCESS.OPENED_BY.eq(user.value))
            .and(EMERGENCY_ACCESS.RECORD_KIND.eq(kind.code))
            .and(EMERGENCY_ACCESS.RECORD_ID.eq(record))
            .and(EMERGENCY_ACCESS.EXPIRES_AT.gt(at.atUtc()))
            .orderBy(EMERGENCY_ACCESS.EXPIRES_AT.desc())
            .limit(1)
            .fetchOne(EMERGENCY_ACCESS.ID)

    /** Those waiting for a review, oldest first, then the latest reviewed; at most [limit]. */
    fun listed(limit: Int): List<EmergencyAccessRecord> {
        val waiting =
            dsl
                .selectFrom(EMERGENCY_ACCESS)
                .where(EMERGENCY_ACCESS.REVIEWED_AT.isNull)
                .orderBy(EMERGENCY_ACCESS.OPENED_AT, EMERGENCY_ACCESS.ID)
                .limit(limit)
                .fetch()
        val reviewed =
            dsl
                .selectFrom(EMERGENCY_ACCESS)
                .where(EMERGENCY_ACCESS.REVIEWED_AT.isNotNull)
                .orderBy(EMERGENCY_ACCESS.OPENED_AT.desc(), EMERGENCY_ACCESS.ID)
                .limit(limit - waiting.size)
                .fetch()
        return (waiting + reviewed).map(::toAccess)
    }

    fun findForUpdate(id: UUID): EmergencyAccessRecord? =
        dsl
            .selectFrom(EMERGENCY_ACCESS)
            .where(EMERGENCY_ACCESS.ID.eq(id))
            .forUpdate()
            .fetchOne()
            ?.let(::toAccess)

    fun review(
        id: UUID,
        review: EmergencyAccessRecord.Review,
    ) {
        dsl
            .update(EMERGENCY_ACCESS)
            .set(EMERGENCY_ACCESS.REVIEWED_AT, review.at.atUtc())
            .set(EMERGENCY_ACCESS.REVIEWED_BY, review.by.value)
            .set(EMERGENCY_ACCESS.JUSTIFIED, review.justified)
            .set(EMERGENCY_ACCESS.REVIEW_NOTE, review.note)
            .where(EMERGENCY_ACCESS.ID.eq(id))
            .execute()
    }

    private fun toAccess(row: Row): EmergencyAccessRecord =
        EmergencyAccessRecord(
            id = row.id,
            siteId = SiteId(row.siteId),
            openedBy = UserId(row.openedBy),
            kind = checkNotNull(RestrictedKind.fromCode(row.recordKind)) { "A stored kind of record is known" },
            recordId = row.recordId,
            visitNumber = row.visitNumber,
            reason = row.reason,
            openedAt = row.openedAt.toInstant(),
            expiresAt = row.expiresAt.toInstant(),
            review =
                row.reviewedAt?.let {
                    EmergencyAccessRecord.Review(
                        it.toInstant(),
                        UserId(checkNotNull(row.reviewedBy)),
                        checkNotNull(row.justified),
                        checkNotNull(row.reviewNote),
                    )
                },
        )
}

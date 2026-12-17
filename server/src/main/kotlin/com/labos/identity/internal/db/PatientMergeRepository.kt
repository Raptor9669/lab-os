package com.labos.identity.internal.db

import com.labos.identity.PatientId
import com.labos.identity.internal.db.jooq.Tables.PATIENT_MERGE
import com.labos.identity.internal.db.jooq.tables.records.PatientMergeRecord
import com.labos.identity.internal.domain.MergeUndoing
import com.labos.identity.internal.domain.PatientMerge
import com.labos.identity.internal.domain.PatientMergeId
import com.labos.platform.TenantContext
import com.labos.platform.UserId
import com.labos.platform.atUtc
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository

/** The current lab's patient merges, each kept, and undone at most once (ADR-059). */
@Repository
internal class PatientMergeRepository(
    private val dsl: DSLContext,
) {
    /**
     * Holds [patients]' merges until the transaction ends, so no two merges or undoings of the same
     * records cross. The locks are taken in one order, so two never wait on each other.
     */
    fun lock(patients: Collection<PatientId>) {
        patients.map { it.value }.distinct().sorted().forEach { patient ->
            dsl.select(
                DSL.field(
                    "pg_advisory_xact_lock(hashtextextended({0}, 0))",
                    Any::class.java,
                    "identity.merge:${TenantContext.current()}:$patient",
                ),
            ).fetch()
        }
    }

    fun insert(merge: PatientMerge) {
        dsl
            .insertInto(PATIENT_MERGE)
            .set(PATIENT_MERGE.ID, merge.id.value)
            .set(PATIENT_MERGE.TENANT_ID, TenantContext.current().value)
            .set(PATIENT_MERGE.KEPT_PATIENT_ID, merge.kept.value)
            .set(PATIENT_MERGE.MERGED_PATIENT_ID, merge.merged.value)
            .set(PATIENT_MERGE.REASON, merge.reason)
            .set(PATIENT_MERGE.MERGED_AT, merge.mergedAt.atUtc())
            .set(PATIENT_MERGE.MERGED_BY, merge.mergedBy?.value)
            .execute()
    }

    fun find(id: PatientMergeId): PatientMerge? =
        dsl.selectFrom(
            PATIENT_MERGE,
        ).where(PATIENT_MERGE.ID.eq(id.value)).fetchOne()?.let(::toMerge)

    /** The merge [merged] is under, while it is. */
    fun currentOf(merged: PatientId): PatientMerge? =
        dsl
            .selectFrom(PATIENT_MERGE)
            .where(PATIENT_MERGE.MERGED_PATIENT_ID.eq(merged.value))
            .and(PATIENT_MERGE.UNDONE_AT.isNull)
            .fetchOne()
            ?.let(::toMerge)

    /** The merges into [kept]: the current ones first, then those undone, each newest first. */
    fun into(kept: PatientId): List<PatientMerge> =
        dsl
            .selectFrom(PATIENT_MERGE)
            .where(PATIENT_MERGE.KEPT_PATIENT_ID.eq(kept.value))
            .orderBy(PATIENT_MERGE.UNDONE_AT.isNotNull, PATIENT_MERGE.MERGED_AT.desc(), PATIENT_MERGE.ID)
            .fetch(::toMerge)

    fun undo(
        id: PatientMergeId,
        undoing: MergeUndoing,
    ) {
        dsl
            .update(PATIENT_MERGE)
            .set(PATIENT_MERGE.UNDONE_AT, undoing.at.atUtc())
            .set(PATIENT_MERGE.UNDONE_BY, undoing.by?.value)
            .set(PATIENT_MERGE.UNDO_REASON, undoing.reason)
            .where(PATIENT_MERGE.ID.eq(id.value))
            .and(PATIENT_MERGE.UNDONE_AT.isNull)
            .execute()
    }

    private fun toMerge(record: PatientMergeRecord): PatientMerge =
        PatientMerge(
            id = PatientMergeId(record.id),
            kept = PatientId(record.keptPatientId),
            merged = PatientId(record.mergedPatientId),
            reason = record.reason,
            mergedAt = record.mergedAt.toInstant(),
            mergedBy = record.mergedBy?.let(::UserId),
            undoing =
                record.undoneAt?.let { at ->
                    MergeUndoing(checkNotNull(record.undoReason), at.toInstant(), record.undoneBy?.let(::UserId))
                },
        )
}

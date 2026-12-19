package com.labos.quality.internal.db

import com.labos.platform.Ids
import com.labos.platform.TenantContext
import com.labos.platform.UserId
import com.labos.platform.atUtc
import com.labos.quality.internal.db.jooq.Tables.PARALLEL_RUN
import com.labos.quality.internal.db.jooq.Tables.PARALLEL_RUN_DIFFERENCE
import com.labos.quality.internal.db.jooq.tables.records.ParallelRunDifferenceRecord
import com.labos.quality.internal.db.jooq.tables.records.ParallelRunRecord
import com.labos.quality.internal.domain.DifferenceKind
import com.labos.quality.internal.domain.FoundDifference
import com.labos.quality.internal.domain.ParallelRun
import com.labos.quality.internal.domain.ParallelRunDifference
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import java.time.Instant
import java.util.UUID

/** Parallel-run comparisons, kept as found, and their differences (ADR-094). Only explanations are ever added later. */
@Repository
internal class ParallelRunRepository(
    private val dsl: DSLContext,
) {
    /** How many of each run's differences are unexplained. */
    private val unexplained =
        DSL
            .field(
                DSL
                    .selectCount()
                    .from(PARALLEL_RUN_DIFFERENCE)
                    .where(PARALLEL_RUN_DIFFERENCE.RUN_ID.eq(PARALLEL_RUN.ID), PARALLEL_RUN_DIFFERENCE.EXPLAINED_AT.isNull),
            ).`as`("unexplained")

    /** Keeps [run] and [differences], numbered in the order found. */
    fun insert(
        run: ParallelRun,
        differences: List<FoundDifference>,
    ) {
        val tenant = TenantContext.current().value
        dsl
            .insertInto(PARALLEL_RUN)
            .set(PARALLEL_RUN.ID, run.id)
            .set(PARALLEL_RUN.TENANT_ID, tenant)
            .set(PARALLEL_RUN.ROWS, run.rows)
            .set(PARALLEL_RUN.SAMPLES, run.samples)
            .set(PARALLEL_RUN.MATCHED, run.matched)
            .set(PARALLEL_RUN.DIFFERENCES, run.differences)
            .set(PARALLEL_RUN.CREATED_AT, run.createdAt.atUtc())
            .set(PARALLEL_RUN.CREATED_BY, run.createdBy.value)
            .execute()
        differences.withIndex().chunked(BATCH).forEach { batch ->
            dsl
                .batchInsert(
                    batch.map { (line, difference) ->
                        dsl.newRecord(PARALLEL_RUN_DIFFERENCE).apply {
                            id = Ids.new()
                            tenantId = tenant
                            runId = run.id
                            this.line = line + 1
                            sampleId = difference.sampleId
                            testCode = difference.testCode
                            parameterCode = difference.parameterCode
                            kind = difference.kind.code
                            earlierText = difference.earlier
                            labOsText = difference.labOs
                        }
                    },
                ).execute()
        }
    }

    /** The latest [limit] runs, the latest first. */
    fun latest(limit: Int): List<ParallelRun> =
        dsl
            .select(PARALLEL_RUN.asterisk(), unexplained)
            .from(PARALLEL_RUN)
            .orderBy(PARALLEL_RUN.CREATED_AT.desc(), PARALLEL_RUN.ID)
            .limit(limit)
            .fetch { toRun(it.into(PARALLEL_RUN), it.get(unexplained)) }

    fun find(id: UUID): ParallelRun? =
        dsl
            .select(PARALLEL_RUN.asterisk(), unexplained)
            .from(PARALLEL_RUN)
            .where(PARALLEL_RUN.ID.eq(id))
            .fetchOne { toRun(it.into(PARALLEL_RUN), it.get(unexplained)) }

    /** [run]'s differences in the order found, only those unexplained if [unexplainedOnly], at most [limit]. */
    fun differences(
        run: UUID,
        unexplainedOnly: Boolean,
        limit: Int,
    ): List<ParallelRunDifference> =
        dsl
            .selectFrom(PARALLEL_RUN_DIFFERENCE)
            .where(PARALLEL_RUN_DIFFERENCE.RUN_ID.eq(run))
            .and(if (unexplainedOnly) PARALLEL_RUN_DIFFERENCE.EXPLAINED_AT.isNull else DSL.noCondition())
            .orderBy(PARALLEL_RUN_DIFFERENCE.LINE)
            .limit(limit)
            .fetch(::toDifference)

    /** [run]'s difference [id], locked for its explanation. */
    fun lockDifference(
        run: UUID,
        id: UUID,
    ): ParallelRunDifference? =
        dsl
            .selectFrom(PARALLEL_RUN_DIFFERENCE)
            .where(PARALLEL_RUN_DIFFERENCE.RUN_ID.eq(run), PARALLEL_RUN_DIFFERENCE.ID.eq(id))
            .forUpdate()
            .fetchOne(::toDifference)

    fun explain(
        id: UUID,
        explanation: String,
        at: Instant,
        by: UserId,
    ) {
        dsl
            .update(PARALLEL_RUN_DIFFERENCE)
            .set(PARALLEL_RUN_DIFFERENCE.EXPLANATION, explanation)
            .set(PARALLEL_RUN_DIFFERENCE.EXPLAINED_AT, at.atUtc())
            .set(PARALLEL_RUN_DIFFERENCE.EXPLAINED_BY, by.value)
            .where(PARALLEL_RUN_DIFFERENCE.ID.eq(id))
            .execute()
    }

    private fun toRun(
        record: ParallelRunRecord,
        unexplained: Int,
    ): ParallelRun =
        ParallelRun(
            id = record.id,
            rows = record.rows,
            samples = record.samples,
            matched = record.matched,
            differences = record.differences,
            unexplained = unexplained,
            createdAt = record.createdAt.toInstant(),
            createdBy = UserId(record.createdBy),
        )

    private fun toDifference(record: ParallelRunDifferenceRecord): ParallelRunDifference =
        ParallelRunDifference(
            id = record.id,
            runId = record.runId,
            found =
                FoundDifference(
                    sampleId = record.sampleId,
                    testCode = record.testCode,
                    parameterCode = record.parameterCode,
                    kind = DifferenceKind.fromCode(record.kind),
                    earlier = record.earlierText,
                    labOs = record.labOsText,
                ),
            explanation =
                record.explainedAt?.let { at ->
                    ParallelRunDifference.Explanation(
                        checkNotNull(record.explanation),
                        at.toInstant(),
                        UserId(checkNotNull(record.explainedBy)),
                    )
                },
        )

    private companion object {
        const val BATCH = 1_000
    }
}

package com.labos.quality.internal.db

import com.labos.catalog.TestId
import com.labos.instruments.AnalyzerId
import com.labos.platform.TenantContext
import com.labos.platform.UserId
import com.labos.platform.atUtc
import com.labos.quality.QcSubject
import com.labos.quality.internal.db.jooq.Tables.QC_MATERIAL
import com.labos.quality.internal.db.jooq.Tables.QC_RESULT
import com.labos.quality.internal.db.jooq.Tables.QC_RUN
import com.labos.quality.internal.db.jooq.Tables.QC_TARGET
import com.labos.quality.internal.db.jooq.Tables.QC_VIOLATION
import com.labos.quality.internal.db.jooq.tables.records.QcRunRecord
import com.labos.quality.internal.db.jooq.tables.records.QcViolationRecord
import com.labos.quality.internal.domain.Deviation
import com.labos.quality.internal.domain.QcPoint
import com.labos.quality.internal.domain.QcRule
import com.labos.quality.internal.domain.QcRun
import com.labos.quality.internal.domain.QcValue
import com.labos.quality.internal.domain.QcViolation
import com.labos.quality.internal.domain.RunStatus
import org.jooq.Condition
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import java.time.Instant
import java.util.UUID

/** One value of a Levey-Jennings chart: its run, the value, its target's mean and SD, and the rules it failed. */
data class ChartPoint(
    val runId: UUID,
    val runAt: Instant,
    val value: QcValue,
)

/** The current lab's QC runs, their values and the violations of rejected runs (ADR-083). */
@Repository
internal class QcRunRepository(
    private val dsl: DSLContext,
) {
    /**
     * Holds [subject]'s QC until the transaction ends, so two runs recorded at once each see the
     * other, and a violation isn't resolved while a run is being recorded.
     */
    fun lock(subject: QcSubject) {
        dsl
            .select(
                DSL.field(
                    "pg_advisory_xact_lock(hashtextextended({0}, 0))",
                    Any::class.java,
                    "quality.qc:${TenantContext.current()}:${subject.analyzerId}:${subject.testId}",
                ),
            ).fetch()
    }

    fun insert(run: QcRun) {
        val tenant = TenantContext.current().value
        dsl
            .insertInto(QC_RUN)
            .set(QC_RUN.ID, run.id)
            .set(QC_RUN.TENANT_ID, tenant)
            .set(QC_RUN.ANALYZER_ID, run.analyzerId.value)
            .set(QC_RUN.TEST_ID, run.testId.value)
            .set(QC_RUN.RUN_AT, run.runAt.atUtc())
            .set(QC_RUN.STATUS, run.status.code)
            .set(QC_RUN.RECORDED_AT, run.recordedAt.atUtc())
            .set(QC_RUN.RECORDED_BY, run.recordedBy.value)
            .execute()
        val rows =
            run.values.map { value ->
                dsl
                    .insertInto(QC_RESULT)
                    .set(QC_RESULT.TENANT_ID, tenant)
                    .set(QC_RESULT.RUN_ID, run.id)
                    .set(QC_RESULT.MATERIAL_ID, value.materialId)
                    .set(QC_RESULT.PARAMETER_CODE, value.parameterCode)
                    .set(QC_RESULT.VALUE, value.value)
                    .set(QC_RESULT.TARGET_ID, value.target.id)
                    .set(QC_RESULT.Z, value.z)
                    .set(QC_RESULT.RULES, codesOf(value.rules))
            }
        dsl.batch(rows).execute()
    }

    /**
     * The values of [parameterCode] in [subject]'s runs up to [runAt], oldest first by when they
     * were run and then by level: the last [perMaterial] of each material, which hold the last
     * [perMaterial] across materials too.
     */
    fun history(
        subject: QcSubject,
        parameterCode: String,
        runAt: Instant,
        perMaterial: Int,
    ): List<QcPoint> {
        val latest =
            DSL
                .rowNumber()
                .over()
                .partitionBy(QC_RESULT.MATERIAL_ID)
                .orderBy(QC_RUN.RUN_AT.desc(), QC_RUN.RECORDED_AT.desc())
                .`as`("latest")
        val values =
            dsl
                .select(
                    QC_RESULT.MATERIAL_ID,
                    QC_MATERIAL.LEVEL,
                    QC_RESULT.VALUE,
                    QC_TARGET.MEAN,
                    QC_TARGET.SD,
                    QC_RUN.RUN_AT,
                    QC_RUN.RECORDED_AT,
                    latest,
                ).from(QC_RESULT)
                .join(QC_RUN)
                .on(QC_RUN.ID.eq(QC_RESULT.RUN_ID))
                .join(QC_TARGET)
                .on(QC_TARGET.ID.eq(QC_RESULT.TARGET_ID))
                .join(QC_MATERIAL)
                .on(QC_MATERIAL.ID.eq(QC_RESULT.MATERIAL_ID))
                .where(of(subject), QC_RESULT.PARAMETER_CODE.eq(parameterCode), QC_RUN.RUN_AT.le(runAt.atUtc()))
                .asTable("history")
        return dsl
            .selectFrom(values)
            .where(values.field(latest)!!.le(perMaterial))
            .orderBy(
                values.field(QC_RUN.RUN_AT)!!.asc(),
                values.field(QC_RUN.RECORDED_AT)!!.asc(),
                values.field(QC_MATERIAL.LEVEL)!!.asc(),
            ).fetch { record ->
                QcPoint(
                    materialId = record[values.field(QC_RESULT.MATERIAL_ID)!!],
                    level = record[values.field(QC_MATERIAL.LEVEL)!!].toInt(),
                    deviation =
                        Deviation(
                            record[values.field(QC_RESULT.VALUE)!!],
                            record[values.field(QC_TARGET.MEAN)!!],
                            record[values.field(QC_TARGET.SD)!!],
                        ),
                )
            }
    }

    fun find(id: UUID): QcRun? = runs(QC_RUN.ID.eq(id), limit = 1).singleOrNull()

    fun findAll(ids: Collection<UUID>): Map<UUID, QcRun> =
        if (ids.isEmpty()) emptyMap() else runs(QC_RUN.ID.`in`(ids), limit = ids.size).associateBy { it.id }

    /** [subject]'s latest runs, latest first, at most [limit]. */
    fun latest(
        subject: QcSubject,
        limit: Int,
    ): List<QcRun> = runs(of(subject), limit)

    /** The values of [parameterCode] with [material] in [subject]'s runs from [from] up to [to], oldest first, at most [limit]. */
    fun chart(
        subject: QcSubject,
        parameterCode: String,
        material: UUID,
        from: Instant,
        to: Instant,
        limit: Int,
    ): List<ChartPoint> {
        val runs =
            dsl
                .selectFrom(QC_RUN)
                .where(of(subject), QC_RUN.RUN_AT.ge(from.atUtc()), QC_RUN.RUN_AT.lt(to.atUtc()))
                .and(
                    DSL.exists(
                        DSL
                            .selectOne()
                            .from(QC_RESULT)
                            .where(
                                QC_RESULT.RUN_ID.eq(QC_RUN.ID),
                                QC_RESULT.MATERIAL_ID.eq(material),
                                QC_RESULT.PARAMETER_CODE.eq(parameterCode),
                            ),
                    ),
                ).orderBy(QC_RUN.RUN_AT, QC_RUN.RECORDED_AT)
                .limit(limit)
                .fetch()
        val values = valuesOf(runs.map { it.id })
        return runs.mapNotNull { run ->
            values[run.id]
                ?.firstOrNull { it.materialId == material && it.parameterCode == parameterCode }
                ?.let { ChartPoint(run.id, run.runAt.toInstant(), it) }
        }
    }

    fun insertViolation(
        violation: QcViolation,
    ) {
        dsl
            .insertInto(QC_VIOLATION)
            .set(QC_VIOLATION.ID, violation.id)
            .set(QC_VIOLATION.TENANT_ID, TenantContext.current().value)
            .set(QC_VIOLATION.RUN_ID, violation.runId)
            .set(QC_VIOLATION.ANALYZER_ID, violation.analyzerId.value)
            .set(QC_VIOLATION.TEST_ID, violation.testId.value)
            .set(QC_VIOLATION.RULES, codesOf(violation.rules))
            .set(QC_VIOLATION.RAISED_AT, violation.raisedAt.atUtc())
            .set(QC_VIOLATION.VERSION, violation.version)
            .execute()
    }

    fun lockViolation(id: UUID): QcViolation? =
        dsl.selectFrom(QC_VIOLATION).where(QC_VIOLATION.ID.eq(id)).forUpdate().fetchOne(::toViolation)

    fun findViolation(id: UUID): QcViolation? = dsl.selectFrom(QC_VIOLATION).where(QC_VIOLATION.ID.eq(id)).fetchOne(::toViolation)

    /** The violation each of [runs] raised, of those that raised one. */
    fun violationsOf(runs: Collection<UUID>): Map<UUID, QcViolation> =
        if (runs.isEmpty()) {
            emptyMap()
        } else {
            dsl.selectFrom(QC_VIOLATION).where(QC_VIOLATION.RUN_ID.`in`(runs)).fetch(::toViolation).associateBy { it.runId }
        }

    /** The open violations, oldest first, or the resolved ones, latest raised first, at most [limit]. */
    fun violations(
        open: Boolean,
        limit: Int,
    ): List<QcViolation> =
        dsl
            .selectFrom(QC_VIOLATION)
            .where(if (open) QC_VIOLATION.RESOLVED_AT.isNull else QC_VIOLATION.RESOLVED_AT.isNotNull)
            .orderBy(if (open) QC_VIOLATION.RAISED_AT.asc() else QC_VIOLATION.RAISED_AT.desc())
            .limit(limit)
            .fetch(::toViolation)

    /** Of [subjects], those with a violation open. */
    fun held(subjects: Collection<QcSubject>): Set<QcSubject> {
        if (subjects.isEmpty()) return emptySet()
        return dsl
            .selectDistinct(QC_VIOLATION.ANALYZER_ID, QC_VIOLATION.TEST_ID)
            .from(QC_VIOLATION)
            .where(
                QC_VIOLATION.RESOLVED_AT.isNull,
                QC_VIOLATION.ANALYZER_ID.`in`(subjects.map { it.analyzerId.value }.toSet()),
                QC_VIOLATION.TEST_ID.`in`(subjects.map { it.testId.value }.toSet()),
            ).fetch { QcSubject(AnalyzerId(it.value1()), TestId(it.value2())) }
            .filterTo(mutableSetOf()) { it in subjects }
    }

    /** [subject]'s latest run after [runAt] that failed no rejection rule, if any. */
    fun passedAfter(
        subject: QcSubject,
        runAt: Instant,
    ): UUID? =
        dsl
            .select(QC_RUN.ID)
            .from(QC_RUN)
            .where(of(subject), QC_RUN.RUN_AT.gt(runAt.atUtc()), QC_RUN.STATUS.ne(RunStatus.REJECTED.code))
            .orderBy(QC_RUN.RUN_AT.desc(), QC_RUN.RECORDED_AT.desc())
            .limit(1)
            .fetchOne(QC_RUN.ID)

    fun resolve(
        violation: QcViolation,
        at: Instant,
        by: UserId,
        correctiveAction: String,
        resolvingRun: UUID,
    ) {
        dsl
            .update(QC_VIOLATION)
            .set(QC_VIOLATION.RESOLVED_AT, at.atUtc())
            .set(QC_VIOLATION.RESOLVED_BY, by.value)
            .set(QC_VIOLATION.CORRECTIVE_ACTION, correctiveAction)
            .set(QC_VIOLATION.RESOLVING_RUN_ID, resolvingRun)
            .set(QC_VIOLATION.VERSION, violation.version + 1)
            .where(QC_VIOLATION.ID.eq(violation.id))
            .execute()
    }

    private fun runs(
        condition: Condition,
        limit: Int,
    ): List<QcRun> {
        val runs =
            dsl
                .selectFrom(QC_RUN)
                .where(condition)
                .orderBy(QC_RUN.RUN_AT.desc(), QC_RUN.RECORDED_AT.desc())
                .limit(limit)
                .fetch()
        val values = valuesOf(runs.map { it.id })
        return runs.map { toRun(it, values[it.id].orEmpty()) }
    }

    /** The values of each of [runs], by their materials' levels and then parameter. */
    private fun valuesOf(runs: Collection<UUID>): Map<UUID, List<QcValue>> {
        if (runs.isEmpty()) return emptyMap()
        return dsl
            .select(QC_RESULT.asterisk(), QC_TARGET.asterisk())
            .from(QC_RESULT)
            .join(QC_TARGET)
            .on(QC_TARGET.ID.eq(QC_RESULT.TARGET_ID))
            .join(QC_MATERIAL)
            .on(QC_MATERIAL.ID.eq(QC_RESULT.MATERIAL_ID))
            .where(QC_RESULT.RUN_ID.`in`(runs))
            .orderBy(QC_MATERIAL.LEVEL, QC_MATERIAL.NAME, QC_RESULT.PARAMETER_CODE)
            .fetch()
            .groupBy({ it[QC_RESULT.RUN_ID] }) { record ->
                QcValue(
                    materialId = record[QC_RESULT.MATERIAL_ID],
                    parameterCode = record[QC_RESULT.PARAMETER_CODE],
                    value = record[QC_RESULT.VALUE],
                    target = QcSetupRepository.toTarget(record.into(QC_TARGET)),
                    z = record[QC_RESULT.Z],
                    rules = rulesOf(record[QC_RESULT.RULES]),
                )
            }
    }

    private fun of(subject: QcSubject): Condition =
        QC_RUN.ANALYZER_ID.eq(subject.analyzerId.value).and(QC_RUN.TEST_ID.eq(subject.testId.value))

    private fun toRun(
        record: QcRunRecord,
        values: List<QcValue>,
    ): QcRun =
        QcRun(
            id = record.id,
            analyzerId = AnalyzerId(record.analyzerId),
            testId = TestId(record.testId),
            runAt = record.runAt.toInstant(),
            status = RunStatus.fromCode(record.status),
            recordedAt = record.recordedAt.toInstant(),
            recordedBy = UserId(record.recordedBy),
            values = values,
        )

    private fun toViolation(record: QcViolationRecord): QcViolation =
        QcViolation(
            id = record.id,
            runId = record.runId,
            analyzerId = AnalyzerId(record.analyzerId),
            testId = TestId(record.testId),
            rules = rulesOf(record.rules),
            raisedAt = record.raisedAt.toInstant(),
            resolvedAt = record.resolvedAt?.toInstant(),
            resolvedBy = record.resolvedBy?.let(::UserId),
            correctiveAction = record.correctiveAction,
            resolvingRunId = record.resolvingRunId,
            version = record.version,
        )

    private fun codesOf(rules: Set<QcRule>): Array<String> = QcRule.entries.filter { it in rules }.map { it.code }.toTypedArray()

    private fun rulesOf(codes: Array<out String>): Set<QcRule> = codes.mapNotNull(QcRule::fromCode).toSet()
}

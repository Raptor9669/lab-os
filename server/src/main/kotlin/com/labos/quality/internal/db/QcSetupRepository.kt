package com.labos.quality.internal.db

import com.labos.catalog.TestId
import com.labos.instruments.AnalyzerId
import com.labos.platform.TenantContext
import com.labos.platform.UserId
import com.labos.platform.atUtc
import com.labos.quality.internal.db.jooq.Tables.QC_MATERIAL
import com.labos.quality.internal.db.jooq.Tables.QC_REQUIREMENT
import com.labos.quality.internal.db.jooq.Tables.QC_RULE_SET
import com.labos.quality.internal.db.jooq.Tables.QC_TARGET
import com.labos.quality.internal.db.jooq.tables.records.QcMaterialRecord
import com.labos.quality.internal.db.jooq.tables.records.QcTargetRecord
import com.labos.quality.internal.domain.QcMaterial
import com.labos.quality.internal.domain.QcRequirement
import com.labos.quality.internal.domain.QcRule
import com.labos.quality.internal.domain.QcRuleSet
import com.labos.quality.internal.domain.QcTarget
import com.labos.quality.internal.domain.WhenQcMissing
import org.jooq.Condition
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import java.time.Instant
import java.util.UUID

/** The current lab's control materials, QC targets and the rules each test uses (ADR-083). */
@Repository
internal class QcSetupRepository(
    private val dsl: DSLContext,
) {
    fun insertMaterial(
        material: QcMaterial,
        by: UserId,
    ) {
        dsl
            .insertInto(QC_MATERIAL)
            .set(QC_MATERIAL.ID, material.id)
            .set(QC_MATERIAL.TENANT_ID, TenantContext.current().value)
            .set(QC_MATERIAL.NAME, material.name)
            .set(QC_MATERIAL.LOT, material.lot)
            .set(QC_MATERIAL.LEVEL, material.level.toShort())
            .set(QC_MATERIAL.EXPIRES_ON, material.expiresOn)
            .set(QC_MATERIAL.CREATED_AT, material.createdAt.atUtc())
            .set(QC_MATERIAL.CREATED_BY, by.value)
            .set(QC_MATERIAL.VERSION, material.version)
            .execute()
    }

    fun materialExists(
        name: String,
        lot: String,
        level: Int,
    ): Boolean = dsl.fetchExists(QC_MATERIAL, QC_MATERIAL.NAME.eq(name), QC_MATERIAL.LOT.eq(lot), QC_MATERIAL.LEVEL.eq(level.toShort()))

    fun findMaterials(ids: Collection<UUID>): Map<UUID, QcMaterial> =
        dsl.selectFrom(QC_MATERIAL).where(QC_MATERIAL.ID.`in`(ids)).fetch(::toMaterial).associateBy { it.id }

    fun lockMaterial(id: UUID): QcMaterial? = dsl.selectFrom(QC_MATERIAL).where(QC_MATERIAL.ID.eq(id)).forUpdate().fetchOne(::toMaterial)

    /** The lab's materials, in use first, by name, lot and level; retired ones only when [retired]. */
    fun materials(retired: Boolean): List<QcMaterial> =
        dsl
            .selectFrom(QC_MATERIAL)
            .where(if (retired) DSL.noCondition() else QC_MATERIAL.RETIRED_AT.isNull)
            .orderBy(QC_MATERIAL.RETIRED_AT.isNotNull, QC_MATERIAL.NAME, QC_MATERIAL.LOT, QC_MATERIAL.LEVEL)
            .fetch(::toMaterial)

    fun retireMaterial(
        id: UUID,
        at: Instant,
        by: UserId,
        version: Int,
    ) {
        dsl
            .update(QC_MATERIAL)
            .set(QC_MATERIAL.RETIRED_AT, at.atUtc())
            .set(QC_MATERIAL.RETIRED_BY, by.value)
            .set(QC_MATERIAL.VERSION, version + 1)
            .where(QC_MATERIAL.ID.eq(id))
            .execute()
    }

    /** Replaces the current target of [target]'s analyzer, test, parameter and material, if any, with [target]. */
    fun setTarget(target: QcTarget) {
        dsl
            .update(QC_TARGET)
            .set(QC_TARGET.REPLACED_AT, target.setAt.atUtc())
            .where(sameSubject(target.analyzerId, target.testId, target.parameterCode, target.materialId), QC_TARGET.REPLACED_AT.isNull)
            .execute()
        dsl
            .insertInto(QC_TARGET)
            .set(QC_TARGET.ID, target.id)
            .set(QC_TARGET.TENANT_ID, TenantContext.current().value)
            .set(QC_TARGET.ANALYZER_ID, target.analyzerId.value)
            .set(QC_TARGET.TEST_ID, target.testId.value)
            .set(QC_TARGET.PARAMETER_CODE, target.parameterCode)
            .set(QC_TARGET.MATERIAL_ID, target.materialId)
            .set(QC_TARGET.MEAN, target.mean)
            .set(QC_TARGET.SD, target.sd)
            .set(QC_TARGET.UNIT, target.unit)
            .set(QC_TARGET.SOURCE, target.source)
            .set(QC_TARGET.SET_AT, target.setAt.atUtc())
            .set(QC_TARGET.SET_BY, target.setBy.value)
            .execute()
    }

    /** The current targets, of [analyzer] and [test] when given, by analyzer, test, parameter and material. */
    fun currentTargets(
        analyzer: AnalyzerId? = null,
        test: TestId? = null,
    ): List<QcTarget> =
        dsl
            .selectFrom(QC_TARGET)
            .where(
                QC_TARGET.REPLACED_AT.isNull,
                analyzer?.let { QC_TARGET.ANALYZER_ID.eq(it.value) } ?: DSL.noCondition(),
                test?.let { QC_TARGET.TEST_ID.eq(it.value) } ?: DSL.noCondition(),
            ).orderBy(QC_TARGET.ANALYZER_ID, QC_TARGET.TEST_ID, QC_TARGET.PARAMETER_CODE, QC_TARGET.MATERIAL_ID)
            .fetch(::toTarget)

    fun findTargets(ids: Collection<UUID>): Map<UUID, QcTarget> =
        dsl.selectFrom(QC_TARGET).where(QC_TARGET.ID.`in`(ids)).fetch(::toTarget).associateBy { it.id }

    /** The rules [test] uses: all the rejection rules when no one chose. */
    fun ruleSet(test: TestId): QcRuleSet =
        dsl.selectFrom(QC_RULE_SET).where(QC_RULE_SET.TEST_ID.eq(test.value)).fetchOne { record ->
            QcRuleSet(
                test,
                record.rules.mapNotNull(QcRule::fromCode).toSet(),
                chosen = true,
                updatedAt = record.updatedAt.toInstant(),
                version = record.version,
            )
        } ?: QcRuleSet(test, QcRule.REJECTION, chosen = false, updatedAt = null, version = 0)

    /** Sets the rules [test] uses, held against a choice made at the same time. */
    fun setRules(
        test: TestId,
        rules: Set<QcRule>,
        at: Instant,
        by: UserId,
    ): Int {
        val codes = QcRule.entries.filter { it in rules }.map { it.code }.toTypedArray()
        return dsl
            .insertInto(QC_RULE_SET)
            .set(QC_RULE_SET.TENANT_ID, TenantContext.current().value)
            .set(QC_RULE_SET.TEST_ID, test.value)
            .set(QC_RULE_SET.RULES, codes)
            .set(QC_RULE_SET.UPDATED_AT, at.atUtc())
            .set(QC_RULE_SET.UPDATED_BY, by.value)
            .set(QC_RULE_SET.VERSION, 1)
            .onConflict(QC_RULE_SET.TENANT_ID, QC_RULE_SET.TEST_ID)
            .doUpdate()
            .set(QC_RULE_SET.RULES, codes)
            .set(QC_RULE_SET.UPDATED_AT, at.atUtc())
            .set(QC_RULE_SET.UPDATED_BY, by.value)
            .set(QC_RULE_SET.VERSION, QC_RULE_SET.VERSION.plus(1))
            .returning(QC_RULE_SET.VERSION)
            .fetchOne()
            ?.version ?: error("The rule set was written")
    }

    /** What the lab does with results measured without QC that passed (ADR-145). */
    fun requirement(): QcRequirement =
        dsl.selectFrom(QC_REQUIREMENT).fetchOne { QcRequirement(WhenQcMissing.fromCode(it.whenMissing), it.withinHours) }
            ?: QcRequirement.DEFAULT

    fun setRequirement(
        requirement: QcRequirement,
        at: Instant,
        by: UserId,
    ) {
        dsl
            .insertInto(QC_REQUIREMENT)
            .set(QC_REQUIREMENT.TENANT_ID, TenantContext.current().value)
            .set(QC_REQUIREMENT.WHEN_MISSING, requirement.whenMissing.code)
            .set(QC_REQUIREMENT.WITHIN_HOURS, requirement.withinHours)
            .set(QC_REQUIREMENT.SET_AT, at.atUtc())
            .set(QC_REQUIREMENT.SET_BY, by.value)
            .onConflict(QC_REQUIREMENT.TENANT_ID)
            .doUpdate()
            .set(QC_REQUIREMENT.WHEN_MISSING, requirement.whenMissing.code)
            .set(QC_REQUIREMENT.WITHIN_HOURS, requirement.withinHours)
            .set(QC_REQUIREMENT.SET_AT, at.atUtc())
            .set(QC_REQUIREMENT.SET_BY, by.value)
            .execute()
    }

    private fun sameSubject(
        analyzer: AnalyzerId,
        test: TestId,
        parameterCode: String,
        material: UUID,
    ): Condition =
        QC_TARGET.ANALYZER_ID
            .eq(analyzer.value)
            .and(QC_TARGET.TEST_ID.eq(test.value))
            .and(QC_TARGET.PARAMETER_CODE.eq(parameterCode))
            .and(QC_TARGET.MATERIAL_ID.eq(material))

    private fun toMaterial(record: QcMaterialRecord): QcMaterial =
        QcMaterial(
            id = record.id,
            name = record.name,
            lot = record.lot,
            level = record.level.toInt(),
            expiresOn = record.expiresOn,
            createdAt = record.createdAt.toInstant(),
            retiredAt = record.retiredAt?.toInstant(),
            version = record.version,
        )

    companion object {
        fun toTarget(record: QcTargetRecord): QcTarget =
            QcTarget(
                id = record.id,
                analyzerId = AnalyzerId(record.analyzerId),
                testId = TestId(record.testId),
                parameterCode = record.parameterCode,
                materialId = record.materialId,
                mean = record.mean,
                sd = record.sd,
                unit = record.unit,
                source = record.source,
                setAt = record.setAt.toInstant(),
                setBy = UserId(record.setBy),
            )
    }
}

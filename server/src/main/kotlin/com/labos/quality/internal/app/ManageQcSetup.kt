package com.labos.quality.internal.app

import com.labos.catalog.TestId
import com.labos.catalog.TestVersionDetails
import com.labos.catalog.Tests
import com.labos.instruments.AnalyzerId
import com.labos.instruments.AnalyzerSummary
import com.labos.instruments.Analyzers
import com.labos.instruments.MeasuredParameter
import com.labos.platform.ActorContext
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.Entitlements
import com.labos.platform.FieldError
import com.labos.platform.Ids
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import com.labos.platform.StaleVersion
import com.labos.platform.TenantContext
import com.labos.platform.UserId
import com.labos.platform.nowMicros
import com.labos.platform.todayInIst
import com.labos.quality.internal.QualityFeatures
import com.labos.quality.internal.QualityPermissions
import com.labos.quality.internal.db.QcSetupRepository
import com.labos.quality.internal.domain.AnalyzerRetired
import com.labos.quality.internal.domain.InvalidMaterial
import com.labos.quality.internal.domain.InvalidRules
import com.labos.quality.internal.domain.InvalidTarget
import com.labos.quality.internal.domain.MaterialExists
import com.labos.quality.internal.domain.MaterialUnusable
import com.labos.quality.internal.domain.NotMeasured
import com.labos.quality.internal.domain.QcMaterial
import com.labos.quality.internal.domain.QcRequirement
import com.labos.quality.internal.domain.QcRule
import com.labos.quality.internal.domain.QcRuleSet
import com.labos.quality.internal.domain.QcTarget
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.math.BigDecimal
import java.time.Clock
import java.time.LocalDate
import java.util.UUID

/** A new control material, as staff entered it. */
internal data class MaterialForm(
    val name: String,
    val lot: String,
    val level: Int,
    val expiresOn: LocalDate,
)

/** A new target, as staff entered it. */
internal data class TargetForm(
    val analyzerId: AnalyzerId,
    val testId: TestId,
    val parameterCode: String,
    val materialId: UUID,
    val mean: BigDecimal,
    val sd: BigDecimal,
    val source: String,
)

/**
 * Setting up internal QC (ADR-083): control materials (REQ-QUAL-001), the lab's own targets
 * (REQ-QUAL-002) and the rejection rules each test uses (REQ-QUAL-004), by signatories and the
 * quality manager. Every change is audited.
 */
@Service
internal class ManageQcSetup(
    private val entitlements: Entitlements,
    private val policy: Policy,
    private val setup: QcSetupRepository,
    private val analyzers: Analyzers,
    private val tests: Tests,
    private val auditLog: AuditLog,
    private val clock: Clock,
) {
    @Transactional
    fun addMaterial(form: MaterialForm): QcMaterial {
        entitlements.require(QualityFeatures.QC)
        policy.require(QualityPermissions.CONFIGURE, Purpose.QUALITY)
        val material =
            QcMaterial(
                id = Ids.new(),
                name = form.name.trim(),
                lot = form.lot.trim(),
                level = form.level,
                expiresOn = form.expiresOn,
                createdAt = clock.nowMicros(),
                retiredAt = null,
                version = 1,
            )
        checkMaterial(material)
        if (setup.materialExists(material.name, material.lot, material.level)) throw MaterialExists()
        setup.insertMaterial(material, actor())
        audit("quality.qc-material.added", MATERIAL, material.id, mapOf("level" to material.level))
        return material
    }

    /** Retires material [id], seen at [version]; retiring a retired one changes nothing. */
    @Transactional
    fun retireMaterial(
        id: UUID,
        version: Int,
    ): QcMaterial {
        entitlements.require(QualityFeatures.QC)
        policy.require(QualityPermissions.CONFIGURE, Purpose.QUALITY)
        val material = setup.lockMaterial(id) ?: throw ResourceNotFound("qc-material")
        if (material.retiredAt != null) return material
        if (material.version != version) throw StaleVersion()
        setup.retireMaterial(id, clock.nowMicros(), actor(), material.version)
        audit("quality.qc-material.retired", MATERIAL, id)
        return checkNotNull(setup.findMaterials(listOf(id))[id])
    }

    /** Sets [form]'s target, replacing the current one of its analyzer, test, parameter and material. */
    @Transactional
    fun setTarget(form: TargetForm): QcTarget {
        entitlements.require(QualityFeatures.QC)
        policy.require(QualityPermissions.CONFIGURE, Purpose.QUALITY)
        val analyzer = usableAnalyzer(form.analyzerId, QualityPermissions.CONFIGURE)
        val source = form.source.trim()
        checkTarget(form.mean, form.sd, source)
        val material = setup.findMaterials(listOf(form.materialId))[form.materialId] ?: throw ResourceNotFound("qc-material")
        if (!material.usableOn(clock.todayInIst())) throw MaterialUnusable()
        val parameter = measuredParameter(analyzer, form.testId, form.parameterCode)
        val target =
            QcTarget(
                id = Ids.new(),
                analyzerId = analyzer.id,
                testId = form.testId,
                parameterCode = parameter.code,
                materialId = material.id,
                mean = form.mean,
                sd = form.sd,
                unit = checkNotNull(parameter.unit),
                source = source,
                setAt = clock.nowMicros(),
                setBy = actor(),
            )
        setup.setTarget(target)
        audit(
            "quality.qc-target.set",
            TARGET,
            target.id,
            mapOf("analyzer" to analyzer.id.value, "test" to form.testId.value, "material" to material.id),
        )
        return target
    }

    /** Sets the rejection rules [test] uses: at least one of them (REQ-QUAL-004). */
    @Transactional
    fun setRules(
        test: TestId,
        rules: Set<QcRule>,
    ): QcRuleSet {
        entitlements.require(QualityFeatures.QC)
        policy.require(QualityPermissions.CONFIGURE, Purpose.QUALITY)
        if (rules.isEmpty() || rules.any { !it.rejection }) throw InvalidRules(listOf(FieldError("rules", "Size")))
        if (tests.approved(listOf(test)).isEmpty()) throw ResourceNotFound("test")
        val version = setup.setRules(test, rules, clock.nowMicros(), actor())
        audit("quality.qc-rule-set.set", RULE_SET, test.value, mapOf("rules" to rules.size, "version" to version))
        return setup.ruleSet(test)
    }

    /** Sets what happens to results measured without QC that passed in time (REQ-QUAL-017); setting the same again changes nothing. */
    @Transactional
    fun setRequirement(requirement: QcRequirement): QcRequirement {
        entitlements.require(QualityFeatures.QC)
        policy.require(QualityPermissions.CONFIGURE, Purpose.QUALITY)
        if (setup.requirement() == requirement) return requirement
        setup.setRequirement(requirement, clock.nowMicros(), actor())
        audit(
            "quality.qc-requirement.set",
            REQUIREMENT,
            TenantContext.current().value,
            mapOf("whenMissing" to requirement.whenMissing, "withinHours" to requirement.withinHours),
        )
        return requirement
    }

    /** [id], which must be at a site the staff member may [permission] at, and not retired. */
    private fun usableAnalyzer(
        id: AnalyzerId,
        permission: String,
    ): AnalyzerSummary {
        val analyzer = analyzers.find(listOf(id))[id]?.takeIf { policy.allows(permission, it.siteId) } ?: throw ResourceNotFound("analyzer")
        if (analyzer.retired) throw AnalyzerRetired()
        return analyzer
    }

    /** [code] of [test]'s active version: numeric, measured rather than calculated, and mapped on [analyzer]. */
    private fun measuredParameter(
        analyzer: AnalyzerSummary,
        test: TestId,
        code: String,
    ): TestVersionDetails.Parameter {
        val orderable = tests.approved(listOf(test))[test] ?: throw ResourceNotFound("test")
        val version = tests.versions(listOf(orderable.versionId)).getValue(orderable.versionId)
        val parameter =
            version.parameters.firstOrNull { it.code == code && it.unit != null && it.calculation == null }
                ?: throw NotMeasured()
        if (MeasuredParameter(test, code) !in analyzers.measures(analyzer.id)) throw NotMeasured()
        return parameter
    }

    private fun checkMaterial(material: QcMaterial) {
        val errors =
            buildList {
                if (!TEXT.matches(material.name) || material.name.length > QcMaterial.MAX_NAME) add(FieldError("name", "Size"))
                if (!TEXT.matches(material.lot) || material.lot.length > QcMaterial.MAX_LOT) add(FieldError("lot", "Size"))
                if (material.level !in QcMaterial.LEVELS) add(FieldError("level", "Range"))
                if (material.expiresOn.isBefore(clock.todayInIst())) add(FieldError("expiresOn", "Past"))
            }
        if (errors.isNotEmpty()) throw InvalidMaterial(errors)
    }

    private fun checkTarget(
        mean: BigDecimal,
        sd: BigDecimal,
        source: String,
    ) {
        val errors =
            buildList {
                if (!QcTarget.fits(mean)) add(FieldError("mean", "Digits"))
                if (!QcTarget.fits(sd)) add(FieldError("sd", "Digits"))
                if (sd.signum() <= 0) add(FieldError("sd", "Positive"))
                if (!TEXT.matches(source) || source.length > QcTarget.MAX_SOURCE) add(FieldError("source", "Size"))
            }
        if (errors.isNotEmpty()) throw InvalidTarget(errors)
    }

    private fun audit(
        action: String,
        entity: String,
        id: UUID,
        detail: Map<String, Any?> = emptyMap(),
    ) {
        auditLog.record(AuditEntry(action, entity, id, Purpose.QUALITY, detail))
    }

    private fun actor(): UserId = checkNotNull(ActorContext.current().userId) { "Staff set up QC" }

    companion object {
        const val MATERIAL = "quality.qc-material"
        const val TARGET = "quality.qc-target"
        const val RULE_SET = "quality.qc-rule-set"
        const val REQUIREMENT = "quality.qc-requirement"

        /** One line of text, without control characters, at least one character that isn't a space. */
        private val TEXT = Regex("^(?=.*\\S)[^\\p{Cntrl}]+$")
    }
}

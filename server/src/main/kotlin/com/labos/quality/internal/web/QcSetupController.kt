package com.labos.quality.internal.web

import com.labos.catalog.TestId
import com.labos.instruments.AnalyzerId
import com.labos.platform.ETags
import com.labos.platform.Idempotency
import com.labos.platform.IdempotentResponse
import com.labos.platform.Purpose
import com.labos.platform.Requires
import com.labos.platform.execute
import com.labos.quality.internal.QualityPermissions
import com.labos.quality.internal.app.FindQc
import com.labos.quality.internal.app.ManageQcSetup
import com.labos.quality.internal.app.MaterialForm
import com.labos.quality.internal.app.TargetForm
import com.labos.quality.internal.domain.QcRequirement
import com.labos.quality.internal.domain.QcRule
import com.labos.quality.internal.domain.WhenQcMissing
import com.labos.quality.internal.web.api.QcSetupApi
import com.labos.quality.internal.web.api.model.ChosenQcRules
import com.labos.quality.internal.web.api.model.NewQcMaterial
import com.labos.quality.internal.web.api.model.NewQcTarget
import com.labos.quality.internal.web.api.model.QcMaterial
import com.labos.quality.internal.web.api.model.QcMaterialList
import com.labos.quality.internal.web.api.model.QcRuleSet
import com.labos.quality.internal.web.api.model.QcTarget
import com.labos.quality.internal.web.api.model.QcTargetList
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.RestController
import java.util.UUID
import com.labos.quality.internal.web.api.model.QcRequirement as QcRequirementView
import com.labos.quality.internal.web.api.model.WhenQcMissing as WhenQcMissingView

/** Setting up internal QC: materials, targets and the rules each test uses (contract: quality.yaml, ADR-083). */
@RestController
internal class QcSetupController(
    private val findQc: FindQc,
    private val manageQcSetup: ManageQcSetup,
    private val idempotency: Idempotency,
) : QcSetupApi {
    @Requires(QualityPermissions.VIEW, Purpose.QUALITY)
    override fun listQcMaterials(includeRetired: Boolean): ResponseEntity<QcMaterialList> =
        ResponseEntity.ok(QcMaterialList(findQc.materials(includeRetired).map { it.toView() }))

    @Requires(QualityPermissions.CONFIGURE, Purpose.QUALITY)
    override fun addQcMaterial(
        idempotencyKey: UUID,
        newQcMaterial: NewQcMaterial,
    ): ResponseEntity<QcMaterial> =
        idempotency
            .execute(idempotencyKey, ADD_MATERIAL, newQcMaterial) {
                val form = MaterialForm(newQcMaterial.name, newQcMaterial.lot, newQcMaterial.level, newQcMaterial.expiresOn)
                IdempotentResponse.created(manageQcSetup.addMaterial(form).toView())
            }.toResponseEntity()

    @Requires(QualityPermissions.CONFIGURE, Purpose.QUALITY)
    override fun retireQcMaterial(
        materialId: UUID,
        ifMatch: String,
    ): ResponseEntity<QcMaterial> = ResponseEntity.ok(manageQcSetup.retireMaterial(materialId, ETags.expectedVersion(ifMatch)).toView())

    @Requires(QualityPermissions.VIEW, Purpose.QUALITY)
    override fun listQcTargets(
        analyzerId: UUID?,
        testId: UUID?,
    ): ResponseEntity<QcTargetList> {
        val targets = findQc.targets(analyzerId?.let(::AnalyzerId), testId?.let(::TestId))
        return ResponseEntity.ok(QcTargetList(targets.items.map { it.toView(targets.names) }))
    }

    @Requires(QualityPermissions.CONFIGURE, Purpose.QUALITY)
    override fun setQcTarget(
        idempotencyKey: UUID,
        newQcTarget: NewQcTarget,
    ): ResponseEntity<QcTarget> =
        idempotency
            .execute(idempotencyKey, SET_TARGET, newQcTarget) {
                val form =
                    TargetForm(
                        analyzerId = AnalyzerId(newQcTarget.analyzerId),
                        testId = TestId(newQcTarget.testId),
                        parameterCode = newQcTarget.parameterCode,
                        materialId = newQcTarget.materialId,
                        mean = newQcTarget.mean,
                        sd = newQcTarget.sd,
                        source = newQcTarget.source,
                    )
                val named = findQc.named(manageQcSetup.setTarget(form))
                IdempotentResponse.created(named.items.toView(named.names))
            }.toResponseEntity()

    @Requires(QualityPermissions.VIEW, Purpose.QUALITY)
    override fun getQcRuleSet(testId: UUID): ResponseEntity<QcRuleSet> = ResponseEntity.ok(findQc.ruleSet(TestId(testId)).toView())

    @Requires(QualityPermissions.VIEW, Purpose.QUALITY)
    override fun getQcRequirement(): ResponseEntity<QcRequirementView> = ResponseEntity.ok(findQc.requirement().toView())

    @Requires(QualityPermissions.CONFIGURE, Purpose.QUALITY)
    override fun setQcRequirement(qcRequirement: QcRequirementView): ResponseEntity<QcRequirementView> {
        val requirement = QcRequirement.of(WhenQcMissing.fromCode(qcRequirement.whenMissing.value), qcRequirement.withinHours)
        return ResponseEntity.ok(manageQcSetup.setRequirement(requirement).toView())
    }

    private fun QcRequirement.toView(): QcRequirementView =
        QcRequirementView(WhenQcMissingView.forValue(whenMissing.code), withinHours)

    @Requires(QualityPermissions.CONFIGURE, Purpose.QUALITY)
    override fun setQcRuleSet(
        testId: UUID,
        chosenQcRules: ChosenQcRules,
    ): ResponseEntity<QcRuleSet> {
        val rules = chosenQcRules.rules.map { code -> checkNotNull(QcRule.fromCode(code.value)) }.toSet()
        return ResponseEntity.ok(manageQcSetup.setRules(TestId(testId), rules).toView())
    }

    private companion object {
        const val ADD_MATERIAL = "quality.qc-materials.create"
        const val SET_TARGET = "quality.qc-targets.create"
    }
}

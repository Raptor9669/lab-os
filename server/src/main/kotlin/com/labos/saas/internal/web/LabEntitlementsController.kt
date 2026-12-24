package com.labos.saas.internal.web

import com.labos.platform.IdempotentResponse
import com.labos.platform.Purpose
import com.labos.platform.Requires
import com.labos.platform.TenantId
import com.labos.platform.atUtc
import com.labos.saas.internal.SaasPermissions
import com.labos.saas.internal.app.LabEntitlements
import com.labos.saas.internal.app.LabEntitlementsView
import com.labos.saas.internal.app.NewOverride
import com.labos.saas.internal.web.api.LabEntitlementsApi
import com.labos.saas.internal.web.api.model.LabFeature
import com.labos.saas.internal.web.api.model.LabLimit
import com.labos.saas.internal.web.api.model.LabOverride
import com.labos.saas.internal.web.api.model.NewLabOverride
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.RestController
import java.util.UUID
import com.labos.saas.internal.web.api.model.LabEntitlements as LabEntitlementsBody

/** What a lab has beyond its plan, for our own team in the ops console (contract: saas.yaml, ADR-146). */
@RestController
internal class LabEntitlementsController(
    private val entitlements: LabEntitlements,
) : LabEntitlementsApi {
    @Requires(SaasPermissions.VIEW_LABS, Purpose.SUPPORT)
    override fun getLabEntitlements(labId: UUID): ResponseEntity<LabEntitlementsBody> =
        ResponseEntity.ok(entitlements.find(TenantId(labId)).toView())

    @Requires(SaasPermissions.CHANGE_PLAN, Purpose.SUPPORT)
    override fun grantLabOverride(
        labId: UUID,
        idempotencyKey: UUID,
        newLabOverride: NewLabOverride,
    ): ResponseEntity<LabEntitlementsBody> {
        val override =
            newLabOverride.let { NewOverride(it.entitlement.trim(), it.included, it.limit, it.reason, it.until?.toInstant()) }
        val receipt = entitlements.grant(idempotencyKey, TenantId(labId), override)
        val now = entitlements.find(TenantId(labId)).toView()
        return IdempotentResponse(receipt.status, now, receipt.replayed).toResponseEntity()
    }

    @Requires(SaasPermissions.CHANGE_PLAN, Purpose.SUPPORT)
    override fun endLabOverride(
        labId: UUID,
        overrideId: UUID,
    ): ResponseEntity<LabEntitlementsBody> {
        entitlements.end(TenantId(labId), overrideId)
        return ResponseEntity.ok(entitlements.find(TenantId(labId)).toView())
    }

    private fun LabEntitlementsView.toView() =
        LabEntitlementsBody(
            features = features.map { LabFeature(it.definition.key, it.definition.description, it.included, it.compliance) },
            limits = limits.map { LabLimit(it.definition.key, it.definition.description, it.value) },
            overrides =
                overrides.map {
                    LabOverride(
                        id = it.id,
                        entitlement = it.entitlement,
                        reason = it.reason,
                        from = it.effectiveFrom.atUtc(),
                        included = it.included,
                        limit = it.limit,
                        until = it.effectiveUntil?.atUtc(),
                    )
                },
        )
}

package com.labos.saas.internal.web

import com.labos.platform.IdempotentResponse
import com.labos.platform.NewSite
import com.labos.platform.NewStaffMember
import com.labos.platform.ProvisionTenant
import com.labos.platform.Purpose
import com.labos.platform.Requires
import com.labos.platform.TenantId
import com.labos.platform.atUtc
import com.labos.saas.internal.SaasPermissions
import com.labos.saas.internal.app.Labs
import com.labos.saas.internal.app.SetUpLab
import com.labos.saas.internal.db.Subscription
import com.labos.saas.internal.domain.PlanVersion
import com.labos.saas.internal.web.api.LabsApi
import com.labos.saas.internal.web.api.model.Lab
import com.labos.saas.internal.web.api.model.LabPage
import com.labos.saas.internal.web.api.model.LabPlan
import com.labos.saas.internal.web.api.model.LabRenewal
import com.labos.saas.internal.web.api.model.LabSetUp
import com.labos.saas.internal.web.api.model.PlanChoice
import com.labos.saas.internal.web.api.model.PlanLimit
import com.labos.saas.internal.web.api.model.PlanList
import com.labos.saas.internal.web.api.model.PlanMove
import com.labos.saas.internal.web.api.model.PlanOffer
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.RestController
import java.net.URI
import java.util.Locale
import java.util.UUID
import com.labos.saas.internal.app.Lab as LabRecord

/** Every lab and its plan, for our own team in the ops console (ADR-035). */
@RestController
internal class LabsController(
    private val labs: Labs,
) : LabsApi {
    @Requires(SaasPermissions.VIEW_LABS, Purpose.SUPPORT)
    override fun listLabs(
        cursor: String?,
        limit: Int,
    ): ResponseEntity<LabPage> {
        // One more than the page, to know whether another follows. The cursor is the last slug shown.
        val found = labs.page(afterSlug = cursor, limit = limit + 1)
        val page = found.take(limit)
        val next = if (found.size > limit) page.last().tenant.slug else null
        return ResponseEntity.ok(LabPage(items = page.map { it.toView() }, nextCursor = next))
    }

    @Requires(SaasPermissions.SET_UP_LAB, Purpose.SUPPORT)
    override fun setUpLab(
        idempotencyKey: UUID,
        labSetUp: LabSetUp,
    ): ResponseEntity<Lab> {
        val receipt = labs.setUp(idempotencyKey, labSetUp.toCommand())
        val lab = labs.find(TenantId(receipt.body.labId)).toView()
        return IdempotentResponse(receipt.status, lab, receipt.replayed).toResponseEntity { location(URI.create("$LABS/${it.id}")) }
    }

    @Requires(SaasPermissions.VIEW_LABS, Purpose.SUPPORT)
    override fun getLab(labId: UUID): ResponseEntity<Lab> = ResponseEntity.ok(labs.find(TenantId(labId)).toView())

    @Requires(SaasPermissions.CHANGE_PLAN, Purpose.SUPPORT)
    override fun changeLabPlan(
        labId: UUID,
        planChoice: PlanChoice,
    ): ResponseEntity<Lab> = ResponseEntity.ok(labs.changePlan(TenantId(labId), planChoice.plan.trim(), planChoice.atOnce == true).toView())

    @Requires(SaasPermissions.CHANGE_PLAN, Purpose.SUPPORT)
    override fun renewLab(
        labId: UUID,
        labRenewal: LabRenewal,
    ): ResponseEntity<Lab> = ResponseEntity.ok(labs.renew(TenantId(labId), labRenewal.renewsOn).toView())

    @Requires(SaasPermissions.VIEW_LABS, Purpose.SUPPORT)
    override fun listPlans(): ResponseEntity<PlanList> = ResponseEntity.ok(PlanList(items = labs.plans().map { it.toOffer() }))

    private fun LabSetUp.toCommand() =
        SetUpLab(
            lab =
                ProvisionTenant(
                    slug = slug,
                    legalName = legalName.trim(),
                    displayName = displayName.trim(),
                    firstSite = site.let { NewSite(it.code, it.name.trim(), it.stateCode, it.pincode) },
                    firstAdmin = admin.let { NewStaffMember(it.displayName.trim(), it.email.trim().lowercase(Locale.ROOT)) },
                ),
            plan = plan.trim(),
            renewsOn = renewsOn,
        )

    private fun LabRecord.toView() =
        Lab(
            id = tenant.id.value,
            slug = tenant.slug,
            legalName = tenant.legalName,
            displayName = tenant.displayName,
            status = Lab.Status.forValue(tenant.status.code),
            createdAt = tenant.createdAt.atUtc(),
            plan = plan?.toView(nextPlan),
        )

    private fun Subscription.toView(next: Subscription?) =
        LabPlan(
            plan = plan,
            version = version,
            effectiveFrom = effectiveFrom.atUtc(),
            renewsOn = renewsOn,
            next = next?.let { PlanMove(plan = it.plan, version = it.version, effectiveFrom = it.effectiveFrom.atUtc()) },
        )

    private fun PlanVersion.toOffer() =
        PlanOffer(
            plan = plan,
            version = version,
            tier = tier,
            features = features.sorted(),
            limits = limits.toSortedMap().map { (key, value) -> PlanLimit(key = key, value = value) },
        )

    private companion object {
        const val LABS = "/ops/v1/saas/labs"
    }
}

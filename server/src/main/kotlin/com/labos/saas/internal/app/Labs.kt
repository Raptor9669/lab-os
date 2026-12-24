package com.labos.saas.internal.app

import com.labos.platform.ActorContext
import com.labos.platform.Idempotency
import com.labos.platform.IdempotentResponse
import com.labos.platform.Policy
import com.labos.platform.PreparedTenant
import com.labos.platform.ProvisionTenant
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import com.labos.platform.TenantContext
import com.labos.platform.TenantId
import com.labos.platform.TenantSlugTaken
import com.labos.platform.TenantSummary
import com.labos.platform.Tenants
import com.labos.platform.execute
import com.labos.platform.nowMicros
import com.labos.platform.todayInIst
import com.labos.saas.internal.SaasPermissions
import com.labos.saas.internal.db.Subscription
import com.labos.saas.internal.db.SubscriptionRepository
import com.labos.saas.internal.domain.PlanCatalogue
import com.labos.saas.internal.domain.PlanVersion
import com.labos.saas.internal.domain.RenewalNotInFuture
import org.springframework.stereotype.Service
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock
import java.time.LocalDate
import java.util.UUID

/** A lab, the plan it is on, and the move waiting to start at renewal, if any. Nothing of its data. */
internal data class Lab(
    val tenant: TenantSummary,
    val plan: Subscription?,
    val nextPlan: Subscription?,
)

/** A new lab and the plan it starts on, its paid term ending on [renewsOn]. */
internal data class SetUpLab(
    val lab: ProvisionTenant,
    val plan: String,
    val renewsOn: LocalDate,
)

/** What setting a lab up returns, and what a retry with the same key gets again. */
internal data class LabSetUpReceipt(
    val labId: UUID,
)

/**
 * Our own team's work on labs in the ops console (ADR-035): finding them, setting them up and
 * moving them between plans. Operators act on one lab at a time, each inside that lab's own
 * tenant context, so row-level security holds for them as for anyone (guide §6.3).
 */
@Service
internal class Labs(
    private val tenants: Tenants,
    private val subscriptions: Subscriptions,
    private val repository: SubscriptionRepository,
    private val catalogue: PlanCatalogue,
    private val idempotency: Idempotency,
    private val policy: Policy,
    private val clock: Clock,
    transactionManager: PlatformTransactionManager,
) {
    private val readOnly = TransactionTemplate(transactionManager).apply { isReadOnly = true }

    /** Up to [limit] labs in slug order, after [afterSlug] when it is given, each with its plan. */
    fun page(
        afterSlug: String?,
        limit: Int,
    ): List<Lab> {
        policy.require(SaasPermissions.VIEW_LABS, Purpose.SUPPORT)
        return tenants.page(afterSlug, limit).map(::withPlan)
    }

    fun find(id: TenantId): Lab {
        policy.require(SaasPermissions.VIEW_LABS, Purpose.SUPPORT)
        return withPlan(tenants.find(id) ?: throw ResourceNotFound(LAB))
    }

    /** The latest version of each plan, lowest tier first: what a lab can be put on. */
    fun plans(): List<PlanVersion> {
        policy.require(SaasPermissions.VIEW_LABS, Purpose.SUPPORT)
        return catalogue.plans.map(catalogue::latest).sortedBy { it.tier }
    }

    /**
     * Sets up a lab and puts it on its plan (guide §24.2), once for each [idempotencyKey].
     *
     * The plan and renewal date are checked first, so a lab is never left without a plan. Keycloak
     * is readied next, outside any transaction. Then, inside the new lab's tenant context, one
     * transaction records the lab, starts its plan and stores the key. The key is stored in the lab
     * it set up, so a retry finds the lab by its slug, and its key there.
     */
    fun setUp(
        idempotencyKey: UUID,
        command: SetUpLab,
    ): IdempotentResponse<LabSetUpReceipt> {
        policy.require(SaasPermissions.SET_UP_LAB, Purpose.SUPPORT)
        catalogue.latest(command.plan)
        if (!command.renewsOn.isAfter(clock.todayInIst())) throw RenewalNotInFuture()

        val existing = tenants.findBySlug(command.lab.slug)
        val prepared: PreparedTenant? = if (existing == null) tenants.prepare(command.lab) else null
        val tenantId = existing?.id ?: checkNotNull(prepared).tenantId
        return TenantContext.runAs(tenantId) {
            idempotency.execute(idempotencyKey, SET_UP_OPERATION, command) {
                // The lab exists, and this key didn't set it up.
                val ready = prepared ?: throw TenantSlugTaken()
                tenants.create(command.lab, ready)
                subscriptions.start(ready.tenantId, command.plan, command.renewsOn, ActorContext.current())
                IdempotentResponse.created(LabSetUpReceipt(ready.tenantId.value))
            }
        }
    }

    /** Moves a lab to [plan], [atOnce] if asked, by the rules of [Subscriptions.change], and returns where it now stands. */
    fun changePlan(
        id: TenantId,
        plan: String,
        atOnce: Boolean,
    ): Lab {
        policy.require(SaasPermissions.CHANGE_PLAN, Purpose.SUPPORT)
        val tenant = tenants.find(id) ?: throw ResourceNotFound(LAB)
        subscriptions.change(tenant.id, plan, atOnce, ActorContext.current())
        return withPlan(tenant)
    }

    /** Records that a lab has paid for a term ending on [renewsOn], by the rules of [Subscriptions.renew]. */
    fun renew(
        id: TenantId,
        renewsOn: LocalDate,
    ): Lab {
        policy.require(SaasPermissions.CHANGE_PLAN, Purpose.SUPPORT)
        val tenant = tenants.find(id) ?: throw ResourceNotFound(LAB)
        subscriptions.renew(tenant.id, renewsOn, ActorContext.current())
        return withPlan(tenant)
    }

    private fun withPlan(tenant: TenantSummary): Lab =
        TenantContext.runAs(tenant.id) {
            requireNotNull(
                readOnly.execute {
                    val now = clock.nowMicros()
                    Lab(tenant, repository.inForceAt(now), repository.startingAfter(now))
                },
            )
        }

    private companion object {
        const val SET_UP_OPERATION = "saas.lab.set-up"

        /** What a missing lab is called in the problem, qualified like every module's entities. */
        const val LAB = "saas.lab"
    }
}

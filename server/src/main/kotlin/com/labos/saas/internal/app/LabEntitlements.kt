package com.labos.saas.internal.app

import com.labos.platform.ActorContext
import com.labos.platform.Entitlements
import com.labos.platform.FeatureDefinition
import com.labos.platform.Idempotency
import com.labos.platform.IdempotentResponse
import com.labos.platform.LimitDefinition
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import com.labos.platform.TenantContext
import com.labos.platform.TenantId
import com.labos.platform.Tenants
import com.labos.platform.execute
import com.labos.platform.nowMicros
import com.labos.saas.internal.SaasPermissions
import com.labos.saas.internal.db.EntitlementOverride
import com.labos.saas.internal.db.EntitlementOverrideRepository
import com.labos.saas.internal.domain.DeclaredEntitlements
import com.labos.saas.internal.domain.InvalidOverride
import com.labos.saas.internal.domain.UnknownEntitlement
import org.springframework.stereotype.Service
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock
import java.time.Instant
import java.util.UUID

/** A feature, and whether a lab has it. A [compliance] feature is in every plan that lets a lab do the work it is for. */
internal data class FeatureStanding(
    val definition: FeatureDefinition,
    val included: Boolean,
    val compliance: Boolean,
)

/** A limit, and what it is for a lab: null for none. */
internal data class LimitStanding(
    val definition: LimitDefinition,
    val value: Long?,
)

/** What a lab's plan and its overrides come to now, and the overrides in force. */
internal data class LabEntitlementsView(
    val features: List<FeatureStanding>,
    val limits: List<LimitStanding>,
    val overrides: List<EntitlementOverride>,
)

/** An add-on, or an agreed limit, as an operator gives it: a feature [included] or not, or a limit's [limit], null for none. */
internal data class NewOverride(
    val entitlement: String,
    val included: Boolean?,
    val limit: Long?,
    val reason: String,
    val until: Instant?,
)

/** What an operator's grant returns, and what a retry with the same key gets again. */
internal data class OverrideReceipt(
    val overrideId: UUID,
)

/**
 * What one lab has beyond its plan, for our own team in the ops console (REQ-SAAS-013, ADR-146): paid
 * add-ons and agreed limits, each with a reason and, if agreed, an end.
 */
@Service
internal class LabEntitlements(
    private val tenants: Tenants,
    private val entitlements: Entitlements,
    private val declared: DeclaredEntitlements,
    private val overrides: EntitlementOverrideRepository,
    private val subscriptions: Subscriptions,
    private val idempotency: Idempotency,
    private val policy: Policy,
    private val clock: Clock,
    transactionManager: PlatformTransactionManager,
) {
    private val readOnly = TransactionTemplate(transactionManager).apply { isReadOnly = true }

    fun find(lab: TenantId): LabEntitlementsView {
        policy.require(SaasPermissions.VIEW_LABS, Purpose.SUPPORT)
        return within(lab) {
            checkNotNull(
                readOnly.execute {
                    val now = entitlements.current()
                    LabEntitlementsView(
                        features =
                            declared.featureDefinitions.map {
                                FeatureStanding(it, it.key in now.features, declared.isCompliance(it.key))
                            },
                        limits = declared.limitDefinitions.map { LimitStanding(it, now.limits[it.key]) },
                        // Of two in force for one feature or limit, only the later-starting one counts.
                        overrides =
                            overrides
                                .inForceAt(clock.nowMicros())
                                .associateBy { it.entitlement }
                                .values
                                .sortedBy { it.entitlement },
                    )
                },
            )
        }
    }

    /** Gives [lab] an add-on or an agreed limit, once for each [idempotencyKey], from now. */
    fun grant(
        idempotencyKey: UUID,
        lab: TenantId,
        override: NewOverride,
    ): IdempotentResponse<OverrideReceipt> {
        policy.require(SaasPermissions.CHANGE_PLAN, Purpose.SUPPORT)
        return within(lab) {
            idempotency.execute(idempotencyKey, GRANT_OPERATION, override) {
                val made =
                    when (override.entitlement) {
                        in declared.features -> grantFeature(lab, override)
                        in declared.limits -> grantLimit(lab, override)
                        else -> throw UnknownEntitlement(override.entitlement)
                    }
                IdempotentResponse.created(OverrideReceipt(made))
            }
        }
    }

    /** Ends override [id] of [lab] now: its plan decides again. */
    fun end(
        lab: TenantId,
        id: UUID,
    ) {
        policy.require(SaasPermissions.CHANGE_PLAN, Purpose.SUPPORT)
        within(lab) { subscriptions.endOverride(lab, id, ActorContext.current()) }
    }

    private fun grantFeature(
        lab: TenantId,
        override: NewOverride,
    ): UUID {
        val included = override.included ?: throw InvalidOverride("Say whether the lab has the feature")
        return subscriptions.overrideFeature(lab, override.entitlement, included, override.reason, override.until, ActorContext.current())
    }

    private fun grantLimit(
        lab: TenantId,
        override: NewOverride,
    ): UUID {
        if (override.included != null) throw InvalidOverride("A limit is a number, or none")
        return subscriptions.overrideLimit(
            lab,
            override.entitlement,
            override.limit,
            override.reason,
            override.until,
            ActorContext.current(),
        )
    }

    private fun <T> within(
        lab: TenantId,
        work: () -> T,
    ): T {
        if (tenants.find(lab) == null) throw ResourceNotFound("saas.lab")
        return TenantContext.runAs(lab, work)
    }

    private companion object {
        const val GRANT_OPERATION = "saas.entitlement-override.grant"
    }
}

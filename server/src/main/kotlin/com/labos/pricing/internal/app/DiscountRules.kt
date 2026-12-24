package com.labos.pricing.internal.app

import com.labos.platform.ActorContext
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.Entitlements
import com.labos.platform.FieldError
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.SiteId
import com.labos.platform.StaffNames
import com.labos.platform.StandardRole
import com.labos.platform.TenantContext
import com.labos.platform.nowMicros
import com.labos.pricing.DiscountLimits
import com.labos.pricing.internal.PricingFeatures
import com.labos.pricing.internal.PricingPermissions
import com.labos.pricing.internal.db.DiscountRuleRepository
import com.labos.pricing.internal.domain.DiscountRule
import com.labos.pricing.internal.domain.InvalidDiscountRule
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/** A discount limit with the display name of who set it; null while the role has the default. */
internal data class NamedDiscountRule(
    val rule: DiscountRule,
    val setBy: String?,
)

/**
 * Each billing role's discount limit (REQ-PRIC-007, ADR-053): what everyone who sees the rates
 * sees, what the lab admin sets, and the current user's limit for billing.
 */
@Service
internal class DiscountRules(
    private val entitlements: Entitlements,
    private val policy: Policy,
    private val rules: DiscountRuleRepository,
    private val auditLog: AuditLog,
    private val names: StaffNames,
    private val clock: Clock,
) : DiscountLimits {
    /** Every billing role's limit, the one set or the default, in [DiscountRule.BILLING_ROLES] order. */
    @Transactional(readOnly = true)
    fun list(): List<NamedDiscountRule> {
        entitlements.requireReadable(PricingFeatures.RATES)
        policy.require(PricingPermissions.VIEW_RATES, Purpose.BILLING)
        return named(effective())
    }

    /** Sets [role]'s limit to [limitPercent]; the last one set stands. */
    @Transactional
    fun set(
        role: StandardRole,
        limitPercent: Int,
    ): NamedDiscountRule {
        entitlements.require(PricingFeatures.RATES)
        policy.require(PricingPermissions.MANAGE_RATES, Purpose.BILLING)
        require(role in DiscountRule.BILLING_ROLES) { "${role.code} doesn't bill" }
        if (limitPercent !in DiscountRule.LIMITS) throw InvalidDiscountRule(listOf(FieldError("limitPercent", "Range")))
        val rule = DiscountRule(role, limitPercent, clock.nowMicros(), ActorContext.current().userId)
        rules.save(rule)
        auditLog.record(
            AuditEntry(
                "pricing.discount-rule.set",
                ENTITY,
                TenantContext.current().value,
                Purpose.BILLING,
                detail = mapOf("role" to role.code, "limitPercent" to limitPercent),
            ),
        )
        return named(listOf(rule)).single()
    }

    @Transactional(readOnly = true)
    override fun ofCurrentUser(site: SiteId): Int {
        val held = policy.roles(site)
        return effective().filter { it.role in held }.maxOfOrNull { it.limitPercent } ?: 0
    }

    private fun effective(): List<DiscountRule> {
        val set = rules.all()
        return DiscountRule.BILLING_ROLES.map { set[it] ?: DiscountRule.default(it) }
    }

    private fun named(rules: List<DiscountRule>): List<NamedDiscountRule> {
        val setters = names.of(rules.mapNotNull { it.setBy }.toSet())
        return rules.map { NamedDiscountRule(it, it.setBy?.let(setters::get)) }
    }

    private companion object {
        const val ENTITY = "pricing.discount-rule"
    }
}

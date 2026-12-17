package com.labos.pricing.internal.web

import com.labos.platform.Purpose
import com.labos.platform.Requires
import com.labos.platform.StandardRole
import com.labos.platform.atUtc
import com.labos.pricing.internal.PricingPermissions
import com.labos.pricing.internal.app.DiscountRules
import com.labos.pricing.internal.app.NamedDiscountRule
import com.labos.pricing.internal.web.api.DiscountRulesApi
import com.labos.pricing.internal.web.api.model.BillingRole
import com.labos.pricing.internal.web.api.model.DiscountRule
import com.labos.pricing.internal.web.api.model.DiscountRuleList
import com.labos.pricing.internal.web.api.model.NewDiscountRule
import org.springframework.core.convert.converter.Converter
import org.springframework.http.ResponseEntity
import org.springframework.stereotype.Component
import org.springframework.web.bind.annotation.RestController

/** Each billing role's discount limit (contract: contracts/openapi/pricing/pricing.yaml, ADR-053). */
@RestController
internal class DiscountRuleController(
    private val discountRules: DiscountRules,
) : DiscountRulesApi {
    @Requires(PricingPermissions.VIEW_RATES, Purpose.BILLING)
    override fun listDiscountRules(): ResponseEntity<DiscountRuleList> =
        ResponseEntity.ok(DiscountRuleList(discountRules.list().map { it.toView() }))

    @Requires(PricingPermissions.MANAGE_RATES, Purpose.BILLING)
    override fun setDiscountRule(
        role: BillingRole,
        newDiscountRule: NewDiscountRule,
    ): ResponseEntity<DiscountRule> = ResponseEntity.ok(discountRules.set(role.toRole(), newDiscountRule.limitPercent).toView())
}

/** Reads `/discount-rules/front_desk` as the contract spells it, not as the enum's name. */
@Component
internal class BillingRoleConverter : Converter<String, BillingRole> {
    override fun convert(source: String): BillingRole = BillingRole.forValue(source)
}

private fun BillingRole.toRole(): StandardRole = checkNotNull(StandardRole.fromCode(value)) { "Unknown role $value" }

private fun NamedDiscountRule.toView(): DiscountRule =
    DiscountRule(
        role = BillingRole.forValue(rule.role.code),
        limitPercent = rule.limitPercent,
        setAt = rule.setAt?.atUtc(),
        setBy = setBy,
    )

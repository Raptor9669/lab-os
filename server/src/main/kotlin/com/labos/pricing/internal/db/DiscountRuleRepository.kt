package com.labos.pricing.internal.db

import com.labos.platform.StandardRole
import com.labos.platform.TenantContext
import com.labos.platform.UserId
import com.labos.platform.atUtc
import com.labos.pricing.internal.db.jooq.Tables.DISCOUNT_RULE
import com.labos.pricing.internal.domain.DiscountRule
import org.jooq.DSLContext
import org.springframework.stereotype.Repository

/** The current lab's discount limits that the lab admin has set; a role with none has the default. */
@Repository
internal class DiscountRuleRepository(
    private val dsl: DSLContext,
) {
    fun all(): Map<StandardRole, DiscountRule> =
        dsl.selectFrom(DISCOUNT_RULE).fetch().associate { record ->
            val role = checkNotNull(StandardRole.fromCode(record.role)) { "Unknown role ${record.role}" }
            role to DiscountRule(role, record.limitPercent.toInt(), record.setAt.toInstant(), UserId(record.setBy))
        }

    fun save(rule: DiscountRule) {
        val setAt = checkNotNull(rule.setAt) { "A rule set has a time" }.atUtc()
        val setBy = checkNotNull(rule.setBy) { "A rule set has a setter" }.value
        dsl
            .insertInto(DISCOUNT_RULE)
            .set(DISCOUNT_RULE.TENANT_ID, TenantContext.current().value)
            .set(DISCOUNT_RULE.ROLE, rule.role.code)
            .set(DISCOUNT_RULE.LIMIT_PERCENT, rule.limitPercent.toShort())
            .set(DISCOUNT_RULE.SET_AT, setAt)
            .set(DISCOUNT_RULE.SET_BY, setBy)
            .onConflict(DISCOUNT_RULE.TENANT_ID, DISCOUNT_RULE.ROLE)
            .doUpdate()
            .set(DISCOUNT_RULE.LIMIT_PERCENT, rule.limitPercent.toShort())
            .set(DISCOUNT_RULE.SET_AT, setAt)
            .set(DISCOUNT_RULE.SET_BY, setBy)
            .execute()
    }
}

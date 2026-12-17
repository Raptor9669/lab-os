package com.labos.pricing.internal.domain

import com.labos.platform.StandardRole
import com.labos.platform.UserId
import java.time.Instant

/**
 * The most a holder of [role] may discount a visit on their own, as a percent of its total
 * (ADR-053). [setAt] and [setBy] are null while the role has the default.
 */
internal data class DiscountRule(
    val role: StandardRole,
    val limitPercent: Int,
    val setAt: Instant? = null,
    val setBy: UserId? = null,
) {
    init {
        require(role in BILLING_ROLES) { "${role.code} doesn't bill" }
        require(limitPercent in LIMITS) { "A limit is a percent from 0 to 100" }
    }

    companion object {
        /** The roles that bill, and so have a limit, in the order the lab admin sees them. */
        val BILLING_ROLES = listOf(StandardRole.FRONT_DESK, StandardRole.ACCOUNTS, StandardRole.LAB_ADMIN)

        val LIMITS = 0..100

        /** Nothing is discounted without the lab admin's say until the admin sets the limits. */
        fun default(role: StandardRole): DiscountRule =
            DiscountRule(
                role,
                if (role ==
                    StandardRole.LAB_ADMIN
                ) {
                    LIMITS.last
                } else {
                    LIMITS.first
                },
            )
    }
}

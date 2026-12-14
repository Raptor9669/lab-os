package com.labos.billing.internal.app

import com.labos.platform.Paise
import org.springframework.boot.context.properties.ConfigurationProperties

/** The billing module's settings, under `labos.billing`. */
@ConfigurationProperties("labos.billing")
data class BillingProperties(
    /**
     * Cash of this many rupees or more is refused, for one bill and from one patient in a day
     * (plan §4.5, guide §12.5). A setting, so a change in the law changes no code.
     */
    val cashLimitRupees: Long,
) {
    init {
        require(cashLimitRupees > 0) { "labos.billing.cash-limit-rupees must be positive" }
    }

    val cashLimit: Paise get() = Paise(Math.multiplyExact(cashLimitRupees, PAISE_PER_RUPEE))

    private companion object {
        const val PAISE_PER_RUPEE = 100L
    }
}

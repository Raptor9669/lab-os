package com.labos.instruments.internal

import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration

/** How long what analyzers' devices are sent stays useful (ADR-043). */
@ConfigurationProperties("labos.instruments")
internal data class InstrumentsProperties(
    /** How long an accepted sample stays in its analyzers' order caches (guide §11.4). */
    val orderCacheKeepFor: Duration = Duration.ofHours(DEFAULT_ORDER_CACHE_HOURS),
    /**
     * How long a device's analyzers wait for it to connect. As long as a device certificate lasts:
     * a device away longer enrols again, as a new device the analyzers move to.
     */
    val setupKeepFor: Duration = Duration.ofDays(DEFAULT_SETUP_DAYS),
) {
    init {
        require(orderCacheKeepFor.isPositive && setupKeepFor.isPositive) { "labos.instruments durations must be positive" }
    }

    private companion object {
        const val DEFAULT_ORDER_CACHE_HOURS = 72L
        const val DEFAULT_SETUP_DAYS = 90L
    }
}

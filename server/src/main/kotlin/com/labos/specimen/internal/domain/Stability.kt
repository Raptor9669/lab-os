package com.labos.specimen.internal.domain

import com.labos.catalog.SampleStability
import com.labos.catalog.SampleTemperature
import java.time.Duration
import java.time.Instant

/**
 * How a sample was outside a test's stability limits when the lab received it (plan §3.3, ADR-111):
 * later after its collection than [limitHours] at [temperature], or, with no [limitHours], sent at a
 * temperature the test's sample isn't kept at. No [temperature] when nobody recorded one.
 */
internal data class StabilityBreach(
    val temperature: SampleTemperature?,
    val limitHours: Int?,
    val elapsed: Duration,
)

internal object StabilityRules {
    /**
     * How a sample, [collected] and then [received], breaks [limits], or null when it is within them.
     * One sent without a recorded [temperature], or received where it was collected, is held to the
     * fewest hours of any.
     */
    fun breach(
        limits: SampleStability,
        collected: Instant,
        received: Instant,
        temperature: SampleTemperature?,
    ): StabilityBreach? {
        val limit = if (temperature == null) limits.tightest else limits.hours[temperature]
        val elapsed = Duration.between(collected, received)
        val within = limit != null && elapsed <= Duration.ofHours(limit.toLong())
        return if (within) null else StabilityBreach(temperature, limit, elapsed)
    }
}

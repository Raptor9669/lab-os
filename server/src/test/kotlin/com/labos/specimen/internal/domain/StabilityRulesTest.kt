package com.labos.specimen.internal.domain

import com.labos.catalog.SampleStability
import com.labos.catalog.SampleTemperature
import com.labos.testkit.Verifies
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.time.Duration
import java.time.Instant

/** When a sample is past a test's stability limits at receipt (ADR-111). Placeholder limits: test data, not clinical content. */
internal class StabilityRulesTest {
    private val collected = Instant.parse("2026-12-20T04:00:00Z")
    private val limits = SampleStability(mapOf(SampleTemperature.ROOM to 4, SampleTemperature.FRIDGE to 24), "Placeholder")

    @Test
    @Verifies("REQ-SPEC-018")
    fun `a sample is within its limit to the last moment of it, at the temperature it was sent at`() {
        breach(Duration.ofHours(4), SampleTemperature.ROOM) shouldBe null
        breach(Duration.ofHours(4).plusSeconds(1), SampleTemperature.ROOM) shouldBe
            StabilityBreach(SampleTemperature.ROOM, 4, Duration.ofHours(4).plusSeconds(1))
        breach(Duration.ofHours(23), SampleTemperature.FRIDGE) shouldBe null
        breach(Duration.ofHours(25), SampleTemperature.FRIDGE) shouldBe
            StabilityBreach(SampleTemperature.FRIDGE, 24, Duration.ofHours(25))
    }

    @Test
    @Verifies("REQ-SPEC-018")
    fun `a temperature the lab set no hours for is a breach however soon the sample came`() {
        breach(Duration.ofMinutes(5), SampleTemperature.FROZEN) shouldBe
            StabilityBreach(SampleTemperature.FROZEN, null, Duration.ofMinutes(5))
    }

    @Test
    @Verifies("REQ-SPEC-018")
    fun `a sample nobody recorded a temperature for is held to the fewest hours of any`() {
        breach(Duration.ofHours(3), null) shouldBe null
        breach(Duration.ofHours(5), null) shouldBe StabilityBreach(null, 4, Duration.ofHours(5))
    }

    private fun breach(
        elapsed: Duration,
        temperature: SampleTemperature?,
    ): StabilityBreach? = StabilityRules.breach(limits, collected, collected + elapsed, temperature)
}

package com.labos.platform.internal.ratelimit

import com.labos.platform.RateLimit
import com.labos.platform.TooManyRequests
import com.labos.testkit.Verifies
import io.kotest.assertions.throwables.shouldThrow
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

@Verifies("REQ-SEC-008")
internal class BucketRateLimitsTest {
    private val clock = MovableClock(Instant.parse("2026-12-14T06:30:00Z"))
    private val limits = BucketRateLimits(clock)
    private val limit = RateLimit("test.codes", tries = 3, per = Duration.ofMinutes(9))

    @Test
    fun `a key gets its tries, then is refused until the period refills them`() {
        repeat(3) { limits.take(limit, "203.0.113.7") }
        shouldThrow<TooManyRequests> { limits.take(limit, "203.0.113.7") }

        clock.advance(Duration.ofMinutes(3))
        limits.take(limit, "203.0.113.7")
        shouldThrow<TooManyRequests> { limits.take(limit, "203.0.113.7") }

        clock.advance(Duration.ofMinutes(9))
        repeat(3) { limits.take(limit, "203.0.113.7") }
    }

    @Test
    fun `each key and each limit counts on its own`() {
        val other = RateLimit("test.pages", tries = 1, per = Duration.ofMinutes(1))
        repeat(3) { limits.take(limit, "203.0.113.7") }

        limits.take(limit, "198.51.100.2")
        limits.take(other, "203.0.113.7")
        shouldThrow<TooManyRequests> { limits.take(other, "203.0.113.7") }
    }

    @Test
    fun `a limit defined twice, differently, is a programming error`() {
        limits.take(limit, "203.0.113.7")

        shouldThrow<IllegalStateException> { limits.take(limit.copy(tries = 4), "203.0.113.7") }
        shouldThrow<IllegalArgumentException> { RateLimit("test.none", tries = 0, per = Duration.ofMinutes(1)) }
        shouldThrow<IllegalArgumentException> { RateLimit("test.none", tries = 1, per = Duration.ZERO) }
    }

    private class MovableClock(
        private var now: Instant,
    ) : Clock() {
        fun advance(by: Duration) {
            now += by
        }

        override fun instant(): Instant = now

        override fun getZone(): ZoneId = ZoneOffset.UTC

        override fun withZone(zone: ZoneId): Clock = this
    }
}

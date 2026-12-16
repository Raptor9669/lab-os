package com.labos.labconnect.common

import com.labos.connect.protocol.Channel
import io.kotest.matchers.comparables.shouldBeGreaterThanOrEqualTo
import io.kotest.matchers.comparables.shouldBeLessThanOrEqualTo
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.io.IOException
import java.time.Duration

internal class BackoffTest {
    private val dropped = Ending.Failed(IOException("Network unreachable"), welcomed = false)

    @Test
    fun `failures wait longer each time, up to a minute, with jitter`() {
        val backoff = Backoff()
        val waits = List(10) { backoff.after(dropped) }
        waits.first() shouldBeLessThanOrEqualTo Backoff.FIRST
        waits.first() shouldBeGreaterThanOrEqualTo Backoff.FIRST.dividedBy(2)
        waits.forEach { it shouldBeLessThanOrEqualTo Backoff.LONGEST }
        waits.last() shouldBeGreaterThanOrEqualTo Backoff.LONGEST.dividedBy(2)
    }

    @Test
    fun `a connection the cloud welcomed starts the waits afresh, and a renewal reconnects at once`() {
        val backoff = Backoff()
        repeat(8) { backoff.after(dropped) }
        backoff.after(Ending.Closed(GOING_AWAY, "Server stopping", welcomed = true)) shouldBeLessThanOrEqualTo Backoff.FIRST
        backoff.after(Ending.Renewed) shouldBe Duration.ZERO
    }

    @Test
    fun `a device the cloud refuses waits long, and one the load balancer can't serve yet doesn't`() {
        val backoff = Backoff()
        Channel.FINAL_CLOSE_CODES.forEach { backoff.after(Ending.Closed(it, "", welcomed = true)) shouldBe Backoff.FINAL }
        backoff.after(Ending.Refused(FORBIDDEN)) shouldBe Backoff.FINAL
        backoff.after(Ending.Refused(UNAVAILABLE)) shouldBeLessThanOrEqualTo Backoff.LONGEST
    }

    private companion object {
        const val GOING_AWAY = 1001
        const val FORBIDDEN = 403
        const val UNAVAILABLE = 503
    }
}

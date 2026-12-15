package com.labos.connect.internal.domain

import com.labos.platform.DeviceId
import com.labos.platform.SiteId
import com.labos.platform.UserId
import com.labos.testkit.Verifies
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.time.Duration
import java.time.Instant
import java.util.UUID

@Verifies("REQ-CONN-005")
internal class DeviceTest {
    @Test
    fun `a device is online while its heartbeats come, and offline once none has for a while`() {
        device(lastSeenAt = null).presence(NOW, OFFLINE_AFTER) shouldBe Presence.OFFLINE
        device(lastSeenAt = NOW - Duration.ofSeconds(89)).presence(NOW, OFFLINE_AFTER) shouldBe Presence.ONLINE
        device(lastSeenAt = NOW - OFFLINE_AFTER).presence(NOW, OFFLINE_AFTER) shouldBe Presence.OFFLINE
        device(lastSeenAt = NOW, status = DeviceStatus.REVOKED).presence(NOW, OFFLINE_AFTER) shouldBe Presence.REVOKED
    }

    @Test
    fun `a clock is shown only when it is further out than the tolerance, either way`() {
        device(clockOffset = null).clockOffsetBeyond(TOLERANCE) shouldBe null
        device(clockOffset = Duration.ofSeconds(30)).clockOffsetBeyond(TOLERANCE) shouldBe null
        device(clockOffset = Duration.ofSeconds(-31)).clockOffsetBeyond(TOLERANCE) shouldBe Duration.ofSeconds(-31)
        device(clockOffset = Duration.ofMinutes(5)).clockOffsetBeyond(TOLERANCE) shouldBe Duration.ofMinutes(5)
    }

    private fun device(
        lastSeenAt: Instant? = null,
        clockOffset: Duration? = null,
        status: DeviceStatus = DeviceStatus.ACTIVE,
    ) = Device(
        id = DeviceId(UUID.randomUUID()),
        siteId = SiteId(UUID.randomUUID()),
        name = "Front desk PC",
        status = status,
        enrolledAt = NOW - Duration.ofDays(1),
        enrolledBy = UserId(UUID.randomUUID()),
        clockOffset = clockOffset,
        lastSeenAt = lastSeenAt,
    )

    private companion object {
        val NOW: Instant = Instant.parse("2026-12-15T05:00:00Z")
        val OFFLINE_AFTER: Duration = Duration.ofSeconds(90)
        val TOLERANCE: Duration = Duration.ofSeconds(30)
    }
}

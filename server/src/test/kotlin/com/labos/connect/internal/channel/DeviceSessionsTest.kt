package com.labos.connect.internal.channel

import com.labos.connect.internal.ConnectProperties
import com.labos.connect.internal.app.ChannelService
import com.labos.testkit.Verifies
import io.kotest.matchers.shouldBe
import io.mockk.mockk
import org.junit.jupiter.api.Test
import java.nio.file.Path
import java.time.Clock

/** The sweep that resends unacknowledged jobs (REQ-CONN-003) runs whenever the context does. */
@Verifies("REQ-CONN-003")
internal class DeviceSessionsTest {
    @Test
    fun `the sweep pauses and resumes with the context as often as asked, and ends with it`() {
        val sessions = DeviceSessions(mockk<ChannelService>(relaxed = true), PROPERTIES, Clock.systemUTC())

        sessions.start()
        sessions.isRunning shouldBe true
        sessions.start()
        sessions.stop()
        sessions.isRunning shouldBe false
        sessions.start()
        sessions.isRunning shouldBe true
        sessions.destroy()
        sessions.isRunning shouldBe false
    }

    private companion object {
        val PROPERTIES =
            ConnectProperties(
                certificates =
                    ConnectProperties.Certificates(
                        authority =
                            ConnectProperties.Authority(
                                type = ConnectProperties.AuthorityType.LOCAL,
                                directory = Path.of("build/test-device-ca"),
                            ),
                    ),
                channel =
                    ConnectProperties.Channel(
                        port = 0,
                        clientCertificate = ConnectProperties.ClientCertificate.TLS,
                    ),
            )
    }
}

package com.labos.labconnect.signer

import com.labos.connect.protocol.Channel
import com.labos.connect.protocol.PairingRequest
import com.labos.connect.protocol.PairingResult
import com.labos.connect.protocol.PairingStarted
import com.labos.connect.protocol.PairingStatus
import com.labos.connect.protocol.ProtocolCodec
import com.labos.labconnect.common.DeviceKeys
import com.labos.labconnect.common.TestCa
import com.labos.testkit.Verifies
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.URI
import java.net.http.HttpClient
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

/** Pairing the signing helper with the code the signatory enters in Lab OS, against a stand-in for the server (ADR-049). */
@Verifies("REQ-CONN-008")
internal class PairingTest {
    @TempDir
    lateinit var directory: Path

    private val codec = ProtocolCodec()
    private val ca = TestCa()
    private val device = UUID.randomUUID()
    private val pairingId = UUID.randomUUID()
    private val checks = AtomicInteger()
    private var csr: String? = null
    private var outcome = PairingStatus.PAIRED
    private val server =
        HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0).apply {
            createContext(Channel.PAIRING_PATH) { exchange ->
                if (exchange.requestMethod == "POST") {
                    val request = codec.read(exchange.requestBody.readAllBytes().decodeToString(), PairingRequest::class.java)
                    csr = request.csr
                    exchange.reply(CREATED, codec.write(PairingStarted(pairingId, "7KQM-3XPD-W9TA", Instant.now().plusSeconds(600))))
                } else if (exchange.requestURI.path == "${Channel.PAIRING_PATH}/demo-lab/$pairingId") {
                    // Waiting for the first two checks, as until the signatory enters the code.
                    val result =
                        when {
                            checks.incrementAndGet() < 3 -> PairingResult(PairingStatus.WAITING)
                            outcome == PairingStatus.PAIRED -> paired()
                            else -> PairingResult(outcome)
                        }
                    exchange.reply(OK, codec.write(result))
                } else {
                    exchange.reply(NOT_FOUND, """{"code":"PLATFORM_NOT_FOUND"}""")
                }
            }
            start()
        }
    private val url = URI("http://localhost:${server.address.port}")

    @AfterEach
    fun stop() = server.stop(0)

    @Test
    fun `the helper shows the code, waits until it is entered, and keeps its certificate only for its own user`() {
        val home = HelperHome(directory.resolve("home"))
        val pairing = Pairing(HttpClient.newHttpClient(), home, Clock.systemUTC(), POLL)
        val started = pairing.start(url, " Demo-Lab ")
        started.code shouldBe "7KQM-3XPD-W9TA"
        val settings = pairing.await(started)

        settings.deviceId shouldBe device
        settings.lab shouldBe "demo-lab"
        checks.get() shouldBe 3
        home.paired shouldBe true
        home.credentials().keys.public shouldBe TestCa.publicKeyOf(checkNotNull(csr))
        Files.getPosixFilePermissions(home.directory) shouldBe PosixFilePermissions.fromString("rwx------")
    }

    @Test
    fun `a code that expires, a server that refuses, and plain http to another machine pair nothing`() {
        val home = HelperHome(directory.resolve("home"))
        val pairing = Pairing(HttpClient.newHttpClient(), home, Clock.systemUTC(), POLL)
        outcome = PairingStatus.EXPIRED
        shouldThrow<PairingFailed> { pairing.await(pairing.start(url, "demo-lab")) }.message shouldContain "expired"
        shouldThrow<PairingFailed> { pairing.await(pairing.start(url, "other-lab")) }.message shouldContain "no longer knows"
        shouldThrow<PairingFailed> { pairing.start(URI("http://lab.example.invalid"), "demo-lab") }.message shouldContain "https://"
        home.paired shouldBe false
    }

    private fun paired() =
        PairingResult(
            status = PairingStatus.PAIRED,
            deviceId = device,
            certificate = ca.chain(TestCa.publicKeyOf(checkNotNull(csr))),
            channelUrl = "wss://localhost:8443${Channel.PATH}",
            channelTrust = DeviceKeys.pem(ca.certificate),
        )

    private fun HttpExchange.reply(
        status: Int,
        body: String,
    ) {
        responseHeaders.add("Content-Type", "application/json")
        val bytes = body.toByteArray()
        sendResponseHeaders(status, bytes.size.toLong())
        responseBody.use { it.write(bytes) }
    }

    private companion object {
        const val OK = 200
        const val CREATED = 201
        const val NOT_FOUND = 404
        val POLL: Duration = Duration.ofMillis(20)
    }
}

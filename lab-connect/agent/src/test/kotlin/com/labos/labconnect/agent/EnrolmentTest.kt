package com.labos.labconnect.agent

import com.labos.connect.protocol.Channel
import com.labos.connect.protocol.EnrolmentRequest
import com.labos.connect.protocol.EnrolmentResponse
import com.labos.connect.protocol.ProtocolCodec
import com.labos.labconnect.common.DeviceKeys
import com.labos.labconnect.common.TestCa
import com.labos.testkit.Verifies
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
import java.util.UUID

/** Enrolling the agent with the lab admin's one-time code, against a stand-in for the server (ADR-042). */
@Verifies("REQ-CONN-001")
internal class EnrolmentTest {
    @TempDir
    lateinit var directory: Path

    private val codec = ProtocolCodec()
    private val ca = TestCa()
    private val device = UUID.randomUUID()
    private val requests = mutableListOf<EnrolmentRequest>()
    private var refuseWith: Pair<Int, String>? = null
    private val server =
        HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0).apply {
            createContext(Channel.ENROLMENT_PATH) { exchange ->
                val request = codec.read(exchange.requestBody.readAllBytes().decodeToString(), EnrolmentRequest::class.java)
                requests.add(request)
                val (status, body) =
                    refuseWith ?: (
                        CREATED to
                            codec.write(
                                EnrolmentResponse(
                                    deviceId = device,
                                    certificate = ca.chain(TestCa.publicKeyOf(request.csr)),
                                    channelUrl = "wss://localhost:8443${Channel.PATH}",
                                    channelTrust = DeviceKeys.pem(ca.certificate),
                                ),
                            )
                    )
                exchange.responseHeaders.add("Content-Type", "application/json")
                val bytes = body.toByteArray()
                exchange.sendResponseHeaders(status, bytes.size.toLong())
                exchange.responseBody.use { it.write(bytes) }
            }
            start()
        }
    private val url = URI("http://localhost:${server.address.port}")

    @AfterEach
    fun stop() = server.stop(0)

    @Test
    fun `the agent sends a request for a key it made itself, and keeps the certificate, only for its own user`() {
        val home = AgentHome(directory.resolve("home"))
        val settings = enrol(home, " Demo-Lab ", "7kqm-3xpd-w9ta")

        requests.single().lab shouldBe "demo-lab"
        requests.single().code shouldBe "7kqm-3xpd-w9ta"
        settings.deviceId shouldBe device
        settings.channelUrl shouldBe URI("wss://localhost:8443${Channel.PATH}")
        home.enrolled shouldBe true
        home.settings() shouldBe settings
        val credentials = home.credentials()
        credentials.keys.public shouldBe TestCa.publicKeyOf(requests.single().csr)
        credentials.chain.last() shouldBe ca.certificate
        credentials.channelTrust shouldBe ca.certificate

        if (Files.getFileStore(directory).supportsFileAttributeView("posix")) {
            PosixFilePermissions.toString(Files.getPosixFilePermissions(home.directory)) shouldBe "rwx------"
            Files.list(home.directory).use { files ->
                files.forEach { PosixFilePermissions.toString(Files.getPosixFilePermissions(it)) shouldBe "rw-------" }
            }
        }
    }

    @Test
    fun `a refused code says what to do, and leaves nothing behind`() {
        val home = AgentHome(directory.resolve("home"))
        refuseWith = UNPROCESSABLE to """{"code":"CONNECT_ENROLMENT_REFUSED","title":"Refused"}"""
        shouldThrow<EnrolmentFailed> { enrol(home, "demo-lab", "0000-0000-0000") }.message.orEmpty() shouldContain
            "Ask the lab admin for a new code"

        refuseWith = TOO_MANY to """{"code":"PLATFORM_TOO_MANY_REQUESTS"}"""
        shouldThrow<EnrolmentFailed> { enrol(home, "demo-lab", "0000-0000-0000") }.message.orEmpty() shouldContain "Wait ten minutes"
        home.enrolled shouldBe false
    }

    @Test
    fun `the code goes over plain HTTP to this machine only`() {
        val home = AgentHome(directory.resolve("home"))
        HttpClient.newHttpClient().use { http ->
            shouldThrow<EnrolmentFailed> {
                Enrolment(http, home, Clock.systemUTC()).enrol(URI("http://lab.example.invalid"), "demo-lab", "0000")
            }
        }
        requests.size shouldBe 0
    }

    private fun enrol(
        home: AgentHome,
        lab: String,
        code: String,
    ): AgentSettings = HttpClient.newHttpClient().use { Enrolment(it, home, Clock.systemUTC()).enrol(url, lab, code) }

    private companion object {
        const val CREATED = 201
        const val UNPROCESSABLE = 422
        const val TOO_MANY = 429
    }
}

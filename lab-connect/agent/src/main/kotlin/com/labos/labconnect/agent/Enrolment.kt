package com.labos.labconnect.agent

import com.labos.connect.protocol.Channel
import com.labos.connect.protocol.EnrolmentRequest
import com.labos.connect.protocol.EnrolmentResponse
import com.labos.connect.protocol.ProtocolCodec
import com.labos.connect.protocol.ProtocolViolation
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.security.cert.CertificateException
import java.time.Clock
import java.time.Duration

/** Why enrolment didn't happen, in words for whoever installs the agent. */
internal class EnrolmentFailed(
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause)

/**
 * Enrols the agent with the lab admin's one-time code (REQ-CONN-001, guide §11.2): it makes its
 * key pair here, sends only a certificate request with the code, and keeps the certificate it
 * gets back. The code goes only over HTTPS, except to this same machine, for development.
 */
internal class Enrolment(
    private val http: HttpClient,
    private val home: AgentHome,
    private val clock: Clock,
) {
    private val codec = ProtocolCodec()

    fun enrol(
        server: URI,
        lab: String,
        code: String,
    ): AgentSettings {
        requireSafe(server)
        val keys = DeviceKeys.newKeyPair()
        val body = codec.write(EnrolmentRequest(lab.trim().lowercase(), code.trim(), DeviceKeys.certificateRequest(keys)))
        val request =
            HttpRequest
                .newBuilder(server.resolve(Channel.ENROLMENT_PATH))
                .header("Content-Type", "application/json")
                .header("Accept", "application/json")
                .timeout(TIMEOUT)
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build()
        val response = http.send(request, HttpResponse.BodyHandlers.ofString())
        if (response.statusCode() != CREATED) throw EnrolmentFailed(refusal(response))
        val enrolled = parse(response.body())
        val credentials =
            try {
                DeviceCredentials(
                    keys,
                    DeviceKeys.certificates(enrolled.certificate),
                    enrolled.channelTrust?.let { DeviceKeys.certificates(it).first() },
                )
            } catch (exception: CertificateException) {
                throw EnrolmentFailed("The server's certificate couldn't be read", exception)
            } catch (exception: IllegalArgumentException) {
                throw EnrolmentFailed("The server's certificate isn't for this device's key", exception)
            }
        val settings = AgentSettings(server, lab.trim().lowercase(), enrolled.deviceId, URI(enrolled.channelUrl), clock.instant())
        home.enrolled(settings, credentials)
        return settings
    }

    private fun requireSafe(server: URI) {
        val local = server.host in LOCAL_HOSTS
        if (server.scheme != "https" && !(server.scheme == "http" && local)) {
            throw EnrolmentFailed("Enrol over https://; plain http:// is only for this machine")
        }
    }

    private fun parse(body: String): EnrolmentResponse =
        try {
            codec.read(body, EnrolmentResponse::class.java)
        } catch (violation: ProtocolViolation) {
            throw EnrolmentFailed("The server's answer wasn't an enrolment", violation)
        }

    private fun refusal(response: HttpResponse<String>): String {
        val problem =
            try {
                codec.read(response.body(), Problem::class.java)
            } catch (_: ProtocolViolation) {
                Problem()
            }
        return when {
            problem.code == "CONNECT_ENROLMENT_REFUSED" -> {
                "The code was refused: it is mistyped, used or expired, or the lab ID is wrong. Ask the lab admin for a new code."
            }

            response.statusCode() == TOO_MANY_REQUESTS -> {
                "Too many tries. Wait ten minutes, then try again with a new code."
            }

            else -> {
                "The server refused the enrolment (${response.statusCode()}${problem.code?.let { " $it" }.orEmpty()})"
            }
        }
    }

    /** The parts of a problem response the agent reads. */
    private data class Problem(
        val code: String? = null,
    )

    private companion object {
        const val CREATED = 201
        const val TOO_MANY_REQUESTS = 429
        val TIMEOUT: Duration = Duration.ofSeconds(30)
        val LOCAL_HOSTS = setOf("localhost", "127.0.0.1", "::1", "[::1]")
    }
}

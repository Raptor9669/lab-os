package com.labos.labconnect.signer

import com.labos.connect.protocol.Channel
import com.labos.connect.protocol.PairingRequest
import com.labos.connect.protocol.PairingResult
import com.labos.connect.protocol.PairingStarted
import com.labos.connect.protocol.PairingStatus
import com.labos.connect.protocol.ProtocolCodec
import com.labos.connect.protocol.ProtocolViolation
import com.labos.labconnect.common.DeviceCredentials
import com.labos.labconnect.common.DeviceKeys
import com.labos.labconnect.common.Servers
import java.io.IOException
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.security.KeyPair
import java.security.cert.CertificateException
import java.time.Clock
import java.time.Duration

/** Why pairing didn't happen, in words for the signatory. */
class PairingFailed(
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause)

/** A pairing begun: the code to show, and the key the certificate will be for. */
class StartedPairing internal constructor(
    val server: URI,
    val lab: String,
    val started: PairingStarted,
    internal val keys: KeyPair,
) {
    val code: String get() = started.code
}

/**
 * Pairs the signing helper with a signatory (REQ-CONN-008, ADR-049): it makes its key pair here,
 * asks the lab's server for a one-time code with only a certificate request, shows the code for
 * the signatory to enter in Lab OS, and asks every [pollEvery] whether they have, until the code
 * expires. Once they have, it keeps the certificate it gets. The code goes only over HTTPS, except
 * to this same machine, for development.
 */
class Pairing(
    private val http: HttpClient,
    private val home: HelperHome,
    private val clock: Clock,
    private val pollEvery: Duration = Duration.ofSeconds(POLL_SECONDS),
) {
    private val codec = ProtocolCodec()

    fun start(
        server: URI,
        lab: String,
    ): StartedPairing {
        if (!Servers.isSafe(server)) throw PairingFailed("Pair over https://; plain http:// is only for this machine")
        val keys = DeviceKeys.newKeyPair()
        val id = lab.trim().lowercase()
        val request =
            HttpRequest
                .newBuilder(server.resolve(Channel.PAIRING_PATH))
                .header("Content-Type", "application/json")
                .header("Accept", "application/json")
                .timeout(TIMEOUT)
                .POST(HttpRequest.BodyPublishers.ofString(codec.write(PairingRequest(id, DeviceKeys.certificateRequest(keys)))))
                .build()
        val response = send(server, request)
        if (response.statusCode() != CREATED) throw PairingFailed(refusal(response))
        return StartedPairing(server, id, read(response.body(), PairingStarted::class.java), keys)
    }

    /** Waits until the signatory enters [pairing]'s code, then keeps what the server gives; [cancelled] stops it. */
    fun await(
        pairing: StartedPairing,
        cancelled: () -> Boolean = { false },
    ): HelperSettings {
        val check =
            HttpRequest
                .newBuilder(pairing.server.resolve("${Channel.PAIRING_PATH}/${pairing.lab}/${pairing.started.pairingId}"))
                .header("Accept", "application/json")
                .timeout(TIMEOUT)
                .GET()
                .build()
        while (!cancelled()) {
            val response = send(pairing.server, check)
            if (response.statusCode() != OK) throw PairingFailed(refusal(response))
            val result = read(response.body(), PairingResult::class.java)
            when (result.status) {
                PairingStatus.PAIRED -> return keep(pairing, result)
                PairingStatus.EXPIRED -> throw PairingFailed("The code expired before it was entered. Start pairing again.")
                PairingStatus.WAITING -> Thread.sleep(pollEvery)
            }
        }
        throw PairingFailed("Pairing was cancelled")
    }

    private fun keep(
        pairing: StartedPairing,
        result: PairingResult,
    ): HelperSettings {
        val credentials =
            try {
                DeviceCredentials(
                    pairing.keys,
                    DeviceKeys.certificates(checkNotNull(result.certificate)),
                    result.channelTrust?.let { DeviceKeys.certificates(it).first() },
                )
            } catch (exception: CertificateException) {
                throw PairingFailed("The server's certificate couldn't be read", exception)
            } catch (exception: IllegalArgumentException) {
                throw PairingFailed("The server's certificate isn't for this helper's key", exception)
            }
        val settings =
            HelperSettings(
                pairing.server,
                pairing.lab,
                checkNotNull(result.deviceId),
                URI(checkNotNull(result.channelUrl)),
                clock.instant(),
            )
        home.paired(settings, credentials)
        return settings
    }

    private fun send(
        server: URI,
        request: HttpRequest,
    ): HttpResponse<String> =
        try {
            http.send(request, HttpResponse.BodyHandlers.ofString())
        } catch (failure: IOException) {
            throw PairingFailed("Couldn't reach $server: ${failure.message}", failure)
        }

    private fun <T : Any> read(
        body: String,
        type: Class<T>,
    ): T =
        try {
            codec.read(body, type)
        } catch (violation: ProtocolViolation) {
            throw PairingFailed("The server's answer wasn't one a signing helper reads", violation)
        }

    private fun refusal(response: HttpResponse<String>): String {
        val code = Servers.problemCode(response.body())
        return when {
            code == "CONNECT_PAIRING_REFUSED" -> "The server refused to pair: check the lab ID, and that Lab Connect is in the lab's plan."
            response.statusCode() == NOT_FOUND -> "The server no longer knows this pairing. Start pairing again."
            response.statusCode() == TOO_MANY_REQUESTS -> "Too many tries. Wait ten minutes, then start pairing again."
            else -> "The server refused to pair (${response.statusCode()}${code?.let { " $it" }.orEmpty()})"
        }
    }

    private companion object {
        const val OK = 200
        const val CREATED = 201
        const val NOT_FOUND = 404
        const val TOO_MANY_REQUESTS = 429
        const val POLL_SECONDS = 3L
        val TIMEOUT: Duration = Duration.ofSeconds(30)
    }
}

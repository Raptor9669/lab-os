package com.labos.labconnect.common

import com.labos.connect.protocol.Ack
import com.labos.connect.protocol.CertificateIssued
import com.labos.connect.protocol.CertificateRequest
import com.labos.connect.protocol.Outcome
import org.slf4j.LoggerFactory
import java.security.KeyPair
import java.security.cert.CertificateException
import java.time.Clock
import java.time.Duration
import java.util.UUID

/**
 * Renews a device's certificate on one connection once less than [renewBefore] is left (guide
 * §11.2): it asks with a new key, keeps the certificate the cloud issues, and has the connection
 * close so the next one uses it. When the cloud refuses, the next connection asks again.
 */
class CertificateRenewal(
    credentials: DeviceCredentials,
    private val outbox: Outbox,
    private val save: (DeviceCredentials) -> Unit,
    private val clock: Clock,
    private val renewBefore: Duration,
) {
    /** The device's key and certificate: renewed ones once the cloud has issued them. */
    var credentials: DeviceCredentials = credentials
        private set

    private var asked: Asked? = null
    private var refused = false

    /** Asks for a new certificate if it is time, and none has been asked for on this connection. */
    fun renewIfDue() {
        if (asked != null || refused || credentials.expiresAt - renewBefore > clock.instant()) return
        val keys = DeviceKeys.newKeyPair()
        val request = UUID.randomUUID()
        asked = Asked(request, keys)
        log.info("The device's certificate expires at {}; asking for a new one", credentials.expiresAt)
        outbox.send(CertificateRequest(DeviceKeys.certificateRequest(keys)), request)
    }

    /** Keeps the certificate the cloud issued for what was asked, and has the connection close. */
    fun issued(issued: CertificateIssued) {
        val request = asked?.takeIf { it.request == issued.requestId } ?: return
        try {
            val renewed = DeviceCredentials(request.keys, DeviceKeys.certificates(issued.certificate), credentials.channelTrust)
            save(renewed)
            credentials = renewed
            asked = null
            log.info("Renewed the device's certificate, valid until {}", renewed.expiresAt)
            outbox.renewed()
        } catch (exception: CertificateException) {
            log.warn("The renewed certificate couldn't be read; the old one stays", exception)
        } catch (exception: IllegalArgumentException) {
            log.warn("The renewed certificate isn't for the new key; the old one stays", exception)
        }
    }

    /** Whether [ack] answered the certificate request: a refusal stops asking on this connection. */
    fun acknowledged(ack: Ack): Boolean {
        if (asked?.request != ack.messageId) return false
        if (ack.outcome == Outcome.FAILED) {
            log.warn("The server refused the certificate request: {}", ack.reason)
            asked = null
            refused = true
        }
        return true
    }

    /** A certificate request waiting on the cloud, and the new key it is for. */
    private class Asked(
        val request: UUID,
        val keys: KeyPair,
    )

    private companion object {
        val log = LoggerFactory.getLogger(CertificateRenewal::class.java)
    }
}

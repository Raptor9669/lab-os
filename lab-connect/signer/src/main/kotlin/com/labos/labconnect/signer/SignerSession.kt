package com.labos.labconnect.signer

import com.labos.connect.protocol.Ack
import com.labos.connect.protocol.CertificateIssued
import com.labos.connect.protocol.Decoded
import com.labos.connect.protocol.Heartbeat
import com.labos.connect.protocol.Hello
import com.labos.connect.protocol.Message
import com.labos.connect.protocol.Outcome
import com.labos.connect.protocol.ProtocolVersions
import com.labos.connect.protocol.SignRequest
import com.labos.connect.protocol.SigningCertificate
import com.labos.connect.protocol.UnknownMessage
import com.labos.connect.protocol.Welcome
import com.labos.labconnect.common.CertificateRenewal
import com.labos.labconnect.common.ChannelSession
import com.labos.labconnect.common.DeviceCredentials
import com.labos.labconnect.common.DeviceKeys
import com.labos.labconnect.common.Outbox
import org.slf4j.LoggerFactory
import java.time.Clock
import java.time.Duration
import java.util.UUID

/**
 * The signing helper's end of one connection (ADR-049): it says hello, offers the token's
 * certificate for the cloud to register, takes the sign requests it is sent, acknowledging each as
 * received, and hands them to the [signer]. It offers the certificate again when the token in the
 * PC changes, and renews the helper's own certificate as an agent does.
 */
class SignerSession(
    private val outbox: Outbox,
    private val signer: Signer,
    private val token: SigningToken,
    private val approver: Approver,
    credentials: DeviceCredentials,
    save: (DeviceCredentials) -> Unit,
    clock: Clock,
    private val helperVersion: String,
    renewBefore: Duration = Duration.ofDays(DEFAULT_RENEW_DAYS),
) : ChannelSession {
    private var welcome: Welcome? = null
    private val renewal = CertificateRenewal(credentials, outbox, save, clock, renewBefore)

    /** The certificate last offered on this connection, and the message it went in. */
    private var offered: Offer? = null

    /** What reading the token last said, so the signatory is told once, not every heartbeat. */
    private var lastProblem: String? = null

    override val version: Int get() = welcome?.protocolVersion ?: ProtocolVersions.CURRENT

    override fun opened() = outbox.send(Hello(helperVersion, ProtocolVersions.SUPPORTED))

    override fun received(decoded: Decoded) {
        when (decoded) {
            is UnknownMessage -> outbox.send(Ack.failed(decoded.id, "This signing helper doesn't know ${decoded.type} messages"))
            is Message -> received(decoded)
        }
    }

    override fun beat() {
        outbox.send(Heartbeat)
        offerCertificate()
        renewal.renewIfDue()
    }

    private fun received(message: Message) {
        when (val payload = message.payload) {
            is Welcome -> {
                welcomed(payload)
            }

            is SignRequest -> {
                if (welcome == null) return ignored(message)
                // Received: whether it is signed is the sign response's to say.
                outbox.send(Ack.done(message.id))
                signer.requested(payload)
            }

            is Ack -> {
                acknowledged(payload)
            }

            is CertificateIssued -> {
                renewal.issued(payload)
            }

            else -> {
                ignored(message)
            }
        }
    }

    private fun welcomed(welcome: Welcome) {
        this.welcome = welcome
        log.info("Connected as signing helper {}, protocol version {}", welcome.deviceId, welcome.protocolVersion)
        approver.tell(Notice(Notice.Level.INFO, "Connected to Lab OS"))
        outbox.welcomed(Duration.ofSeconds(welcome.heartbeatSeconds.toLong()))
        signer.connected(outbox)
        offerCertificate()
        renewal.renewIfDue()
    }

    /** Offers the token's certificate, if there is one and it isn't the one offered last on this connection. */
    private fun offerCertificate() {
        if (welcome == null) return
        val chain =
            try {
                token.certificates().maxByOrNull { it.first().notBefore }
            } catch (failure: TokenFailure) {
                problem(failure.message.orEmpty())
                return
            }
        if (chain == null) return problem("The token holds no certificate that can sign")
        lastProblem = null
        val fingerprint = Signer.fingerprint(chain.first())
        if (offered?.fingerprint == fingerprint) return
        val id = UUID.randomUUID()
        offered = Offer(fingerprint, id)
        outbox.send(SigningCertificate(chain.joinToString("") { DeviceKeys.pem(it) }), id)
    }

    private fun acknowledged(ack: Ack) {
        if (offered?.message == ack.messageId) {
            if (ack.outcome == Outcome.DONE) {
                approver.tell(Notice(Notice.Level.INFO, "Your token's certificate is registered in Lab OS"))
            } else {
                approver.tell(Notice(Notice.Level.WARNING, "Lab OS didn't register your token's certificate: ${ack.reason.orEmpty()}"))
            }
        } else if (!renewal.acknowledged(ack) && !signer.acknowledged(ack)) {
            log.debug("An acknowledgement of nothing this helper is waiting on: {}", ack.messageId)
        }
    }

    private fun problem(text: String) {
        if (text == lastProblem) return
        lastProblem = text
        approver.tell(Notice(Notice.Level.WARNING, text))
    }

    private fun ignored(message: Message) {
        log.warn("Ignored a {} message the cloud doesn't send a signing helper at this point", message.type.code)
    }

    private data class Offer(
        val fingerprint: String,
        val message: UUID,
    )

    private companion object {
        const val DEFAULT_RENEW_DAYS = 30L
        val log = LoggerFactory.getLogger(SignerSession::class.java)
    }
}

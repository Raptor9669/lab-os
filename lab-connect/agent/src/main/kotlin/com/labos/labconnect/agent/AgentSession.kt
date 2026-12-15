package com.labos.labconnect.agent

import com.labos.connect.protocol.Ack
import com.labos.connect.protocol.AnalyzerMessage
import com.labos.connect.protocol.Analyzers
import com.labos.connect.protocol.CertificateIssued
import com.labos.connect.protocol.CertificateRequest
import com.labos.connect.protocol.Decoded
import com.labos.connect.protocol.Heartbeat
import com.labos.connect.protocol.Hello
import com.labos.connect.protocol.Message
import com.labos.connect.protocol.OrderCache
import com.labos.connect.protocol.Outcome
import com.labos.connect.protocol.Payload
import com.labos.connect.protocol.Print
import com.labos.connect.protocol.ProtocolVersions
import com.labos.connect.protocol.UnknownMessage
import com.labos.connect.protocol.Welcome
import com.labos.labconnect.agent.analyzers.AnalyzerHub
import org.slf4j.LoggerFactory
import java.io.IOException
import java.security.KeyPair
import java.security.cert.CertificateException
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.UUID

/** Where a session's messages go, and what it asks of its connection. */
internal interface Outbox {
    /** Sends [payload] as a message of its own, with [id]. */
    fun send(
        payload: Payload,
        id: UUID = UUID.randomUUID(),
    )

    /** The cloud welcomed the agent: heartbeats go every [heartbeat] from now on. */
    fun welcomed(heartbeat: Duration)

    /** The device has a new certificate: the connection closes, and the next one uses it. */
    fun renewed()
}

/**
 * The agent's end of one connection (guide §11.3, ADR-042, ADR-043), apart from the socket: it
 * says hello, prints the jobs it is sent and acknowledges each, once, keeps the analyzers and
 * order-cache entries it is sent, sends the analyzer messages the cloud hasn't stored until it
 * acknowledges them, and renews the device's certificate once less than [renewBefore] is left.
 * Messages arrive, and the analyzer messages go, one at a time.
 */
internal class AgentSession(
    private val outbox: Outbox,
    private val home: AgentHome,
    private var credentials: DeviceCredentials,
    private val printers: PrinterPort,
    private val handled: HandledJobs,
    private val analyzers: AnalyzerHub,
    private val clock: Clock,
    private val agentVersion: String,
    private val renewBefore: Duration = Duration.ofDays(DEFAULT_RENEW_DAYS),
    private val resendAfter: Duration = RESEND_AFTER,
) {
    private var welcome: Welcome? = null
    private var renewal: Renewal? = null

    /** When each analyzer message was last sent on this connection, until the cloud acknowledges it. */
    private val inFlight = HashMap<UUID, Instant>()

    /** The cloud refused a renewal on this connection: the next connection asks again. */
    private var renewalRefused = false

    /** The protocol version the cloud agreed; the current one until it has. */
    val version: Int get() = welcome?.protocolVersion ?: ProtocolVersions.CURRENT

    /** Says hello: the first message of every connection. */
    fun opened() = outbox.send(Hello(agentVersion, ProtocolVersions.SUPPORTED))

    /** Handles what the cloud sent. */
    fun received(decoded: Decoded) {
        when (decoded) {
            is UnknownMessage -> outbox.send(Ack.failed(decoded.id, "This agent doesn't know ${decoded.type} messages"))
            is Message -> received(decoded)
        }
    }

    /** Every heartbeat: says the agent is there, sends again what wasn't acknowledged, and renews the certificate when it is time. */
    fun beat() {
        outbox.send(Heartbeat)
        sendJournal()
        renewIfDue()
    }

    /**
     * Sends the analyzer messages the cloud hasn't acknowledged, oldest first: those not sent on
     * this connection, and those sent more than [resendAfter] ago; at most [MAX_IN_FLIGHT] wait for
     * an acknowledgement at a time.
     */
    fun sendJournal() {
        if (welcome == null) return
        val now = clock.instant()
        val due = analyzers.journal.pending().filter { inFlight[it.id]?.let { sent -> sent + resendAfter <= now } ?: true }
        val room = MAX_IN_FLIGHT - inFlight.count { (_, sent) -> sent + resendAfter > now }
        due.take(room.coerceAtLeast(0)).forEach { journaled ->
            outbox.send(journaled.message, journaled.id)
            inFlight[journaled.id] = now
        }
    }

    private fun received(message: Message) {
        when (val payload = message.payload) {
            is Welcome -> welcomed(payload)
            is Print -> if (welcome == null) ignored(message) else outbox.send(print(message.id, payload))
            is Analyzers -> if (welcome == null) ignored(message) else outbox.send(configure(message.id, payload))
            is OrderCache -> if (welcome == null) ignored(message) else outbox.send(cache(message.id, payload))
            is CertificateIssued -> issued(payload)
            is Ack -> acknowledged(payload)
            Heartbeat, is Hello, is CertificateRequest, is AnalyzerMessage -> ignored(message)
        }
    }

    private fun welcomed(welcome: Welcome) {
        this.welcome = welcome
        val offset = Duration.between(clock.instant(), welcome.serverTime)
        if (offset.abs() > CLOCK_TOLERANCE) log.warn("This PC's clock is {} s off the server's; set it right", -offset.toSeconds())
        log.info("Connected as device {}, protocol version {}", welcome.deviceId, welcome.protocolVersion)
        outbox.welcomed(Duration.ofSeconds(welcome.heartbeatSeconds.toLong()))
        sendJournal()
        renewIfDue()
    }

    private fun configure(
        id: UUID,
        update: Analyzers,
    ): Ack =
        try {
            analyzers.configure(update.analyzers)
            log.info("The cloud sent {} analyzers", update.analyzers.size)
            Ack.done(id)
        } catch (exception: IOException) {
            log.warn("Couldn't keep the analyzers the cloud sent", exception)
            Ack.failed(id, "The agent couldn't keep its analyzers: ${exception.message}")
        }

    private fun cache(
        id: UUID,
        update: OrderCache,
    ): Ack =
        try {
            analyzers.cache(update.entries)
            Ack.done(id)
        } catch (exception: IOException) {
            log.warn("Couldn't keep the order-cache entries the cloud sent", exception)
            Ack.failed(id, "The agent couldn't keep its order cache: ${exception.message}")
        }

    private fun print(
        id: UUID,
        print: Print,
    ): Ack {
        handled.outcomeOf(id)?.let { done ->
            log.info("Job {} was handled already; acknowledged again", id)
            return done
        }
        val ack =
            try {
                printers.send(print.printer, print.bytes())
                log.info("Printed job {} on {}", id, print.printer)
                Ack.done(id)
            } catch (exception: IOException) {
                log.warn("Couldn't print job {} on {}: {}", id, print.printer, exception.message)
                Ack.failed(id, "The printer at ${print.printer} couldn't be reached: ${exception.message}")
            } catch (exception: IllegalArgumentException) {
                Ack.failed(id, "The job's commands couldn't be read: ${exception.message}")
            }
        handled.record(ack)
        return ack
    }

    private fun renewIfDue() {
        val asking = renewal != null || renewalRefused
        if (welcome == null || asking || credentials.expiresAt - renewBefore > clock.instant()) return
        val keys = DeviceKeys.newKeyPair()
        val request = UUID.randomUUID()
        renewal = Renewal(request, keys)
        log.info("The device's certificate expires at {}; asking for a new one", credentials.expiresAt)
        outbox.send(CertificateRequest(DeviceKeys.certificateRequest(keys)), request)
    }

    private fun issued(issued: CertificateIssued) {
        val asked = renewal?.takeIf { it.request == issued.requestId } ?: return
        try {
            val renewed = DeviceCredentials(asked.keys, DeviceKeys.certificates(issued.certificate), credentials.channelTrust)
            home.save(renewed)
            credentials = renewed
            renewal = null
            log.info("Renewed the device's certificate, valid until {}", renewed.expiresAt)
            outbox.renewed()
        } catch (exception: CertificateException) {
            log.warn("The renewed certificate couldn't be read; the old one stays", exception)
        } catch (exception: IllegalArgumentException) {
            log.warn("The renewed certificate isn't for the new key; the old one stays", exception)
        }
    }

    private fun acknowledged(ack: Ack) {
        if (analyzers.journal.contains(ack.messageId)) {
            inFlight.remove(ack.messageId)
            if (ack.outcome ==
                Outcome.DONE
            ) {
                analyzers.journal.stored(ack.messageId)
            } else {
                analyzers.journal.refused(ack.messageId, ack.reason.orEmpty())
            }
            sendJournal()
        } else if (ack.outcome == Outcome.FAILED && renewal?.request == ack.messageId) {
            log.warn("The server refused the certificate request: {}", ack.reason)
            renewal = null
            renewalRefused = true
        }
    }

    private fun ignored(message: Message) {
        log.warn("Ignored a {} message the cloud doesn't send at this point", message.type.code)
    }

    /** A certificate request the agent is waiting on, and the new key it is for. */
    private class Renewal(
        val request: UUID,
        val keys: KeyPair,
    )

    private companion object {
        const val DEFAULT_RENEW_DAYS = 30L
        const val MAX_IN_FLIGHT = 50
        val RESEND_AFTER: Duration = Duration.ofSeconds(60)
        val CLOCK_TOLERANCE: Duration = Duration.ofSeconds(30)
        val log = LoggerFactory.getLogger(AgentSession::class.java)
    }
}

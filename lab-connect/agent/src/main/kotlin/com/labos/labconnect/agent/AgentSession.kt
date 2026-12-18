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
import com.labos.connect.protocol.Print
import com.labos.connect.protocol.PrintDocument
import com.labos.connect.protocol.ProtocolVersions
import com.labos.connect.protocol.SignDeclined
import com.labos.connect.protocol.SignRequest
import com.labos.connect.protocol.SignResponse
import com.labos.connect.protocol.SigningCertificate
import com.labos.connect.protocol.UnknownMessage
import com.labos.connect.protocol.Welcome
import com.labos.labconnect.agent.analyzers.AnalyzerHub
import com.labos.labconnect.common.CertificateRenewal
import com.labos.labconnect.common.ChannelSession
import com.labos.labconnect.common.DeviceCredentials
import com.labos.labconnect.common.Outbox
import org.slf4j.LoggerFactory
import java.io.IOException
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.UUID

/**
 * The agent's end of one connection (guide §11.3, ADR-042, ADR-043), apart from the socket: it
 * says hello, prints the jobs it is sent and acknowledges each, once, keeps the analyzers and
 * order-cache entries it is sent, sends the analyzer messages the cloud hasn't stored until it
 * acknowledges them, and renews the device's certificate once less than renewBefore is left.
 * Messages arrive, and the analyzer messages go, one at a time.
 */
internal class AgentSession(
    private val outbox: Outbox,
    home: AgentHome,
    credentials: DeviceCredentials,
    private val printers: PrinterPort,
    private val documents: DocumentPort,
    private val handled: HandledJobs,
    private val analyzers: AnalyzerHub,
    private val clock: Clock,
    private val agentVersion: String,
    renewBefore: Duration = Duration.ofDays(DEFAULT_RENEW_DAYS),
    private val resendAfter: Duration = RESEND_AFTER,
) : ChannelSession {
    private var welcome: Welcome? = null
    private val renewal = CertificateRenewal(credentials, outbox, home::save, clock, renewBefore)

    /** When each analyzer message was last sent on this connection, until the cloud acknowledges it. */
    private val inFlight = HashMap<UUID, Instant>()

    override val version: Int get() = welcome?.protocolVersion ?: ProtocolVersions.CURRENT

    /** Says hello: the first message of every connection. */
    override fun opened() = outbox.send(Hello(agentVersion, ProtocolVersions.SUPPORTED))

    override fun received(decoded: Decoded) {
        when (decoded) {
            is UnknownMessage -> outbox.send(Ack.failed(decoded.id, "This agent doesn't know ${decoded.type} messages"))
            is Message -> received(decoded)
        }
    }

    /** Every heartbeat: says the agent is there, sends again what wasn't acknowledged, and renews the certificate when it is time. */
    override fun beat() {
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

            is PrintDocument -> if (welcome == null) ignored(message) else outbox.send(print(message.id, payload))

            is Analyzers -> if (welcome == null) ignored(message) else outbox.send(configure(message.id, payload))

            is OrderCache -> if (welcome == null) ignored(message) else outbox.send(cache(message.id, payload))

            // A signing helper's messages: never sent to an agent.
            is SigningCertificate, is SignRequest, is SignResponse, is SignDeclined -> ignored(message)

            is CertificateIssued -> renewal.issued(payload)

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
    ): Ack =
        once(id) {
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
        }

    private fun print(
        id: UUID,
        print: PrintDocument,
    ): Ack =
        once(id) {
            try {
                documents.print(print.queue, print.tray, print.copies, print.bytes())
                log.info("Printed document job {} on {}", id, print.queue)
                Ack.done(id)
            } catch (exception: DocumentNotPrinted) {
                log.warn("Couldn't print document job {} on {}: {}", id, print.queue, exception.message)
                Ack.failed(id, exception.message.orEmpty())
            } catch (exception: IllegalArgumentException) {
                Ack.failed(id, "The job's document couldn't be read: ${exception.message}")
            }
        }

    /** How job [id] went: handled now by [handle], or as it went the first time, without handling it again. */
    private fun once(
        id: UUID,
        handle: () -> Ack,
    ): Ack {
        handled.outcomeOf(id)?.let { done ->
            log.info("Job {} was handled already; acknowledged again", id)
            return done
        }
        return handle().also(handled::record)
    }

    private fun renewIfDue() {
        if (welcome != null) renewal.renewIfDue()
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
        } else {
            renewal.acknowledged(ack)
        }
    }

    private fun ignored(message: Message) {
        log.warn("Ignored a {} message the cloud doesn't send at this point", message.type.code)
    }

    private companion object {
        const val DEFAULT_RENEW_DAYS = 30L
        const val MAX_IN_FLIGHT = 50
        val RESEND_AFTER: Duration = Duration.ofSeconds(60)
        val CLOCK_TOLERANCE: Duration = Duration.ofSeconds(30)
        val log = LoggerFactory.getLogger(AgentSession::class.java)
    }
}

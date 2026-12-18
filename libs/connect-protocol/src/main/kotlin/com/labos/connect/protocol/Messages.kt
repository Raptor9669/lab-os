package com.labos.connect.protocol

import com.fasterxml.jackson.annotation.JsonInclude
import com.fasterxml.jackson.annotation.JsonProperty
import java.time.Instant
import java.util.Base64
import java.util.UUID

/**
 * One message on the channel between a Lab Connect device and the cloud (implementation guide
 * §11.3, ADR-042, ADR-049): the envelope, around one [payload]. [id] is a UUIDv7, and a receiver
 * drops a second message with the same one.
 */
data class Message(
    val id: UUID,
    /** The protocol version the message is written in. */
    val v: Int,
    val sentAt: Instant,
    val payload: Payload,
) : Decoded {
    val type: MessageType get() = MessageType.of(payload)
}

/** What a message carries. Each type has a JSON Schema in `contracts/lab-connect/v<version>/`. */
sealed interface Payload

/** Who sends a type of message. */
enum class Sender {
    /** The device: a Lab Connect agent or a signing helper, as [MessageType.devices] says. */
    AGENT,
    CLOUD,

    /** Either side: acknowledgements. */
    EITHER,
}

/**
 * The two programs that keep a channel open (guide §11.1): the agent, for a site's analyzers and
 * printers, and the signing helper, for one signatory's DSC token (ADR-049).
 */
enum class DeviceKind(
    val code: String,
) {
    AGENT("agent"),
    SIGNING_HELPER("signing_helper"),
    ;

    companion object {
        fun fromCode(code: String): DeviceKind = entries.first { it.code == code }
    }
}

/**
 * Every type of message in protocol version 1, by the name the envelope's `type` gives it, with
 * the kinds of device it passes between the cloud and. A device sent, or sending, a type that
 * isn't its kind's refuses it, or is refused, with an [Ack] that says so.
 */
enum class MessageType(
    val code: String,
    val sender: Sender,
    val devices: Set<DeviceKind>,
    /** The payload's class: each type has its own. */
    val payloadClass: Class<out Payload>,
) {
    HELLO("hello", Sender.AGENT, EVERY_DEVICE, Hello::class.java),
    WELCOME("welcome", Sender.CLOUD, EVERY_DEVICE, Welcome::class.java),
    HEARTBEAT("heartbeat", Sender.AGENT, EVERY_DEVICE, Heartbeat::class.java),
    ACK("ack", Sender.EITHER, EVERY_DEVICE, Ack::class.java),
    PRINT("print", Sender.CLOUD, AGENTS, Print::class.java),
    PRINT_DOCUMENT("print.document", Sender.CLOUD, AGENTS, PrintDocument::class.java),
    CERTIFICATE_REQUEST("certificate.request", Sender.AGENT, EVERY_DEVICE, CertificateRequest::class.java),
    CERTIFICATE_ISSUED("certificate.issued", Sender.CLOUD, EVERY_DEVICE, CertificateIssued::class.java),
    ANALYZERS("analyzers", Sender.CLOUD, AGENTS, Analyzers::class.java),
    ORDER_CACHE("order.cache", Sender.CLOUD, AGENTS, OrderCache::class.java),
    ANALYZER_MESSAGE("analyzer.message", Sender.AGENT, AGENTS, AnalyzerMessage::class.java),
    SIGNING_CERTIFICATE("signing.certificate", Sender.AGENT, SIGNING_HELPERS, SigningCertificate::class.java),
    SIGN_REQUEST("sign.request", Sender.CLOUD, SIGNING_HELPERS, SignRequest::class.java),
    SIGN_RESPONSE("sign.response", Sender.AGENT, SIGNING_HELPERS, SignResponse::class.java),
    SIGN_DECLINED("sign.declined", Sender.AGENT, SIGNING_HELPERS, SignDeclined::class.java),
    ;

    companion object {
        fun fromCode(code: String): MessageType? = entries.firstOrNull { it.code == code }

        fun of(payload: Payload): MessageType = entries.first { it.payloadClass.isInstance(payload) }
    }
}

private val EVERY_DEVICE: Set<DeviceKind> = DeviceKind.entries.toSet()
private val AGENTS: Set<DeviceKind> = setOf(DeviceKind.AGENT)
private val SIGNING_HELPERS: Set<DeviceKind> = setOf(DeviceKind.SIGNING_HELPER)

/** The device's first message on a new connection. */
data class Hello(
    /** The program's own version, such as `2027.05.1`. */
    val agentVersion: String,
    /** Every protocol version the agent speaks. */
    val protocolVersions: List<Int>,
) : Payload

/** The cloud's answer to [Hello]: the version chosen, and how the agent is to keep in touch. */
data class Welcome(
    val protocolVersion: Int,
    val deviceId: UUID,
    /** The cloud's clock, for the agent to compare its own with (guide §6.5). */
    val serverTime: Instant,
    /** How often the agent sends a [Heartbeat]. */
    val heartbeatSeconds: Int,
) : Payload

/** The agent is still there. It carries nothing and is never acknowledged. */
data object Heartbeat : Payload

/** The outcome of handling a message. */
enum class Outcome {
    @JsonProperty("done")
    DONE,

    @JsonProperty("failed")
    FAILED,
}

/**
 * The receiver has handled the message [messageId], with this [outcome]. The sender sends a
 * message again until it is acknowledged; the receiver acknowledges a repeat without handling it
 * again.
 */
data class Ack(
    val messageId: UUID,
    val outcome: Outcome,
    /** Why it failed, in the receiver's words, such as a printer's error. */
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val reason: String? = null,
) : Payload {
    init {
        require(outcome == Outcome.FAILED || reason == null) { "Only a failure has a reason" }
        require(reason == null || reason.length <= MAX_REASON_LENGTH) { "A reason is at most $MAX_REASON_LENGTH characters" }
    }

    companion object {
        const val MAX_REASON_LENGTH = 500

        fun done(messageId: UUID): Ack = Ack(messageId, Outcome.DONE)

        /** A failure, with [reason] cut to [MAX_REASON_LENGTH] characters. */
        fun failed(
            messageId: UUID,
            reason: String,
        ): Ack = Ack(messageId, Outcome.FAILED, reason.take(MAX_REASON_LENGTH))
    }
}

/** Where a printer on the lab's network takes raw printer commands (guide §11.7). */
data class PrinterAddress(
    val host: String,
    val port: Int,
) {
    init {
        require(host.isNotBlank()) { "A printer needs a host" }
        require(port in 1..MAX_PORT) { "A port is between 1 and $MAX_PORT" }
    }

    override fun toString(): String = "$host:$port"

    private companion object {
        const val MAX_PORT = 65_535
    }
}

/** A print job: [data] goes to the printer unchanged. */
data class Print(
    val printer: PrinterAddress,
    /** The printer commands, such as ZPL, in base64. */
    val data: String,
) : Payload {
    init {
        require(data.isNotEmpty()) { "A print job prints something" }
    }

    fun bytes(): ByteArray = Base64.getDecoder().decode(data)

    companion object {
        fun of(
            printer: PrinterAddress,
            commands: ByteArray,
        ): Print = Print(printer, Base64.getEncoder().encodeToString(commands))
    }
}

/**
 * A document print job (ADR-082): the agent prints the PDF in [data] on the print queue named
 * [queue] on its PC, from [tray] if one is named, [copies] times.
 */
data class PrintDocument(
    val queue: String,
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val tray: String?,
    val copies: Int,
    /** The PDF, in base64. */
    val data: String,
) : Payload {
    init {
        require(queue.isNotBlank() && queue.length <= MAX_NAME_LENGTH) { "A document goes to a print queue's name" }
        require(tray == null || (tray.isNotBlank() && tray.length <= MAX_NAME_LENGTH)) { "A tray has a name" }
        require(copies in COPIES) { "A document prints in ${COPIES.first} to ${COPIES.last} copies" }
        require(data.isNotEmpty()) { "A print job prints something" }
    }

    fun bytes(): ByteArray = Base64.getDecoder().decode(data)

    override fun toString(): String = "PrintDocument($queue, $tray, $copies copies)"

    companion object {
        /** The longest queue or tray name. */
        const val MAX_NAME_LENGTH = 200

        /** How many copies a job may print. */
        val COPIES = 1..5

        /** The largest PDF a job carries: in base64, with the envelope, it stays under [Channel.MAX_MESSAGE_BYTES]. */
        const val MAX_PDF_BYTES = 760_000

        fun of(
            queue: String,
            tray: String?,
            copies: Int,
            pdf: ByteArray,
        ): PrintDocument {
            require(pdf.size <= MAX_PDF_BYTES) { "A document prints at most $MAX_PDF_BYTES bytes" }
            return PrintDocument(queue, tray, copies, Base64.getEncoder().encodeToString(pdf))
        }
    }
}

/** The agent asks for a new certificate, for a new key pair, before its own expires. */
data class CertificateRequest(
    /** A PKCS #10 certificate request, in PEM. */
    val csr: String,
) : Payload

/** The cloud's answer to a [CertificateRequest]. */
data class CertificateIssued(
    /** The message that asked for it. */
    val requestId: UUID,
    /** The new certificate, then the device CA's, in PEM. */
    val certificate: String,
) : Payload

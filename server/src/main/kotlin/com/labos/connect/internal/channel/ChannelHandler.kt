package com.labos.connect.internal.channel

import com.labos.connect.internal.app.ChannelService
import com.labos.connect.internal.domain.CertificateRequestInvalid
import com.labos.connect.protocol.Ack
import com.labos.connect.protocol.AnalyzerMessage
import com.labos.connect.protocol.Analyzers
import com.labos.connect.protocol.CertificateIssued
import com.labos.connect.protocol.CertificateRequest
import com.labos.connect.protocol.Channel
import com.labos.connect.protocol.Heartbeat
import com.labos.connect.protocol.Hello
import com.labos.connect.protocol.Message
import com.labos.connect.protocol.OrderCache
import com.labos.connect.protocol.Print
import com.labos.connect.protocol.ProtocolCodec
import com.labos.connect.protocol.ProtocolViolation
import com.labos.connect.protocol.UnknownMessage
import com.labos.connect.protocol.Welcome
import org.slf4j.LoggerFactory
import org.slf4j.MDC
import org.springframework.web.socket.CloseStatus
import org.springframework.web.socket.TextMessage
import org.springframework.web.socket.WebSocketSession
import org.springframework.web.socket.handler.TextWebSocketHandler

/**
 * The cloud's end of the channel (guide §11.3, ADR-042, ADR-043). The agent says hello first;
 * after that it sends heartbeats, acknowledgements of what it was sent, certificate requests and
 * analyzer messages. A message the protocol doesn't allow closes the channel; a type this server
 * doesn't know is acknowledged as failed, so a newer agent stops sending it.
 */
internal class ChannelHandler(
    private val sessions: DeviceSessions,
    private val channel: ChannelService,
) : TextWebSocketHandler() {
    private val codec = ProtocolCodec()

    override fun afterConnectionEstablished(session: WebSocketSession) {
        val live = sessions.opened(session, DeviceHandshake.deviceOf(session.attributes))
        log.info("Device {} connected", live.device.deviceId)
    }

    override fun handleTextMessage(
        session: WebSocketSession,
        message: TextMessage,
    ) {
        val live = sessions.of(session) ?: return
        MDC.putCloseable(MDC_DEVICE, live.device.deviceId.toString()).use {
            try {
                when (val decoded = codec.decode(message.payload)) {
                    is Message -> handle(live, decoded)
                    is UnknownMessage -> sessions.send(live, Ack.failed(decoded.id, "Unknown message type ${decoded.type}"))
                }
            } catch (violation: ProtocolViolation) {
                log.warn("Device {} broke the protocol: {}", live.device.deviceId, violation.message)
                live.close(Channel.CLOSE_PROTOCOL_VIOLATION, "Protocol violation")
            }
        }
    }

    private fun handle(
        live: LiveSession,
        message: Message,
    ) {
        val payload = message.payload
        if (!live.ready && payload !is Hello) throw ProtocolViolation("${message.type.code} before hello")
        when (payload) {
            is Hello -> greet(live, payload, message)

            Heartbeat -> if (!channel.heartbeat(live.device)) live.close(Channel.CLOSE_REVOKED, "The lab revoked this device")

            is Ack -> channel.acknowledged(live.device, payload)

            is CertificateRequest -> renew(live, payload, message)

            is AnalyzerMessage -> sessions.send(live, channel.analyzerMessage(live.device, message.id, payload))

            is Welcome, is Print, is CertificateIssued, is Analyzers, is OrderCache -> throw ProtocolViolation(
                "${message.type.code} is the cloud's to send",
            )
        }
    }

    private fun greet(
        live: LiveSession,
        hello: Hello,
        message: Message,
    ) {
        if (live.ready) throw ProtocolViolation("A second hello")
        val welcome = channel.greet(live.device, hello, message.sentAt)
        if (welcome == null) {
            live.close(Channel.CLOSE_NO_COMMON_VERSION, "No protocol version in common")
            return
        }
        sessions.send(live, welcome, version = welcome.protocolVersion)
        sessions.ready(live, welcome.protocolVersion)
    }

    private fun renew(
        live: LiveSession,
        request: CertificateRequest,
        message: Message,
    ) {
        try {
            channel.certificateRequested(live.device, message.id, request)?.let { sessions.send(live, it) }
            sessions.send(live, Ack.done(message.id))
        } catch (invalid: CertificateRequestInvalid) {
            sessions.send(live, Ack.failed(message.id, invalid.message.orEmpty()))
        }
    }

    override fun handleTransportError(
        session: WebSocketSession,
        exception: Throwable,
    ) {
        log.info("A device channel failed", exception)
    }

    override fun afterConnectionClosed(
        session: WebSocketSession,
        status: CloseStatus,
    ) {
        sessions.closed(session)
        log.info("Device {} disconnected: {}", DeviceHandshake.deviceOf(session.attributes).deviceId, status.code)
    }

    private companion object {
        const val MDC_DEVICE = "deviceId"
        val log = LoggerFactory.getLogger(ChannelHandler::class.java)
    }
}

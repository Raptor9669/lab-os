package com.labos.connect.internal.channel

import com.labos.connect.internal.ConnectProperties
import com.labos.connect.internal.ConnectProperties.ClientCertificate
import com.labos.connect.internal.app.ChannelService
import com.labos.connect.internal.app.ConnectedDevice
import com.labos.connect.internal.ca.DeviceCertificates
import com.labos.connect.internal.ca.Pem
import com.labos.connect.internal.ca.serial
import jakarta.servlet.http.HttpServletRequest
import org.slf4j.LoggerFactory
import org.springframework.http.HttpStatus
import org.springframework.http.server.ServerHttpRequest
import org.springframework.http.server.ServerHttpResponse
import org.springframework.http.server.ServletServerHttpRequest
import org.springframework.web.socket.WebSocketHandler
import org.springframework.web.socket.server.HandshakeInterceptor
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.security.cert.X509Certificate
import java.time.Clock

/**
 * Lets a device open the channel only with a certificate of its own (REQ-CONN-002, ADR-042): the
 * device CA signed it, it is within its dates, and the database says the device may connect with
 * it. Everything else is refused with 403, and the refusal is logged without the certificate.
 */
internal class DeviceHandshake(
    private val properties: ConnectProperties,
    private val connector: ChannelConnector,
    private val certificates: DeviceCertificates,
    private val channel: ChannelService,
    private val clock: Clock,
) : HandshakeInterceptor {
    override fun beforeHandshake(
        request: ServerHttpRequest,
        response: ServerHttpResponse,
        wsHandler: WebSocketHandler,
        attributes: MutableMap<String, Any>,
    ): Boolean {
        val servlet = (request as? ServletServerHttpRequest)?.servletRequest
        val channelPort = connector.port()
        val presented = servlet?.takeIf { channelPort != null && it.localPort == channelPort }?.let(::certificateOf)
        val subject = presented?.let { certificates.subjectOf(it, clock.instant()) }
        val device = subject?.let { channel.admit(it, presented.serial()) }
        if (device == null) {
            log.warn(
                "Refused a channel: {}",
                if (presented ==
                    null
                ) {
                    "no certificate"
                } else {
                    "certificate not accepted for ${subject?.deviceId}"
                },
            )
            response.setStatusCode(HttpStatus.FORBIDDEN)
            return false
        }
        attributes[DEVICE] = device
        return true
    }

    override fun afterHandshake(
        request: ServerHttpRequest,
        response: ServerHttpResponse,
        wsHandler: WebSocketHandler,
        exception: Exception?,
    ) = Unit

    private fun certificateOf(request: HttpServletRequest): X509Certificate? =
        when (properties.channel.clientCertificate) {
            ClientCertificate.TLS -> {
                (request.getAttribute(TLS_CERTIFICATES) as? Array<*>)?.firstOrNull() as? X509Certificate
            }

            // URL-encoded PEM, as the load balancer's verify mode sends it.
            ClientCertificate.HEADER -> {
                request.getHeader(CERTIFICATE_HEADER)?.let(::decoded)?.let { Pem.certificates(it).firstOrNull() }
            }
        }

    private fun decoded(header: String): String? =
        try {
            URLDecoder.decode(header, StandardCharsets.UTF_8)
        } catch (_: IllegalArgumentException) {
            null
        }

    companion object {
        /** The session attribute that holds the [ConnectedDevice]. */
        const val DEVICE = "connect.device"

        /** The leaf certificate the mutual-TLS load balancer checked (guide §11.2). */
        const val CERTIFICATE_HEADER = "X-Amzn-Mtls-Clientcert-Leaf"
        private const val TLS_CERTIFICATES = "jakarta.servlet.request.X509Certificate"
        private val log = LoggerFactory.getLogger(DeviceHandshake::class.java)

        fun deviceOf(attributes: Map<String, Any>): ConnectedDevice = attributes[DEVICE] as ConnectedDevice
    }
}

package com.labos.connect.internal.channel

import com.labos.connect.internal.ConnectProperties
import com.labos.connect.internal.ConnectProperties.ClientCertificate
import com.labos.connect.internal.ca.DeviceCertificateAuthority
import com.labos.connect.internal.ca.Keys
import com.labos.connect.protocol.Channel
import org.apache.catalina.connector.Connector
import org.apache.coyote.http11.Http11NioProtocol
import org.apache.tomcat.util.net.SSLHostConfig
import org.apache.tomcat.util.net.SSLHostConfigCertificate
import org.apache.tomcat.util.threads.VirtualThreadExecutor
import org.springframework.boot.tomcat.servlet.TomcatServletWebServerFactory
import org.springframework.boot.web.server.WebServerFactoryCustomizer
import java.net.URI
import java.security.KeyStore
import java.security.cert.X509Certificate
import java.time.Clock
import java.time.Duration

/**
 * The channel's own port (guide §11.2, ADR-042), a second Tomcat connector beside the main one.
 * In production it is plain HTTP behind the mutual-TLS load balancer, which passes the device's
 * certificate in a header; in development and tests the server ends TLS here itself, with a
 * certificate from the device CA, and requires a client certificate the device CA signed.
 */
internal class ChannelConnector(
    private val properties: ConnectProperties,
    private val authority: DeviceCertificateAuthority,
    private val clock: Clock,
) : WebServerFactoryCustomizer<TomcatServletWebServerFactory> {
    private val settings = properties.channel

    @Volatile
    private var connector: Connector? = null

    override fun customize(factory: TomcatServletWebServerFactory) {
        val made = Connector(Http11NioProtocol::class.java.name)
        made.port = settings.port
        val protocol = made.protocolHandler as Http11NioProtocol
        protocol.executor = VirtualThreadExecutor("connect-channel-")
        if (settings.clientCertificate == ClientCertificate.TLS) {
            made.scheme = "https"
            made.secure = true
            protocol.isSSLEnabled = true
            protocol.addSslHostConfig(tls())
        }
        factory.addAdditionalConnectors(made)
        connector = made
    }

    /** The port the channel listens on; null until the server has started, and in tests with no server. */
    fun port(): Int? = connector?.localPort?.takeIf { it > 0 }

    /** Where agents open the channel. */
    fun url(): URI = settings.publicUrl ?: URI("wss://${settings.hostNames.first()}:${port() ?: settings.port}${Channel.PATH}")

    /** What agents trust for the channel's TLS, when the server ends it with the device CA's certificate. */
    fun trust(): X509Certificate? = authority.certificate.takeIf { settings.clientCertificate == ClientCertificate.TLS }

    private fun tls(): SSLHostConfig {
        val keys = Keys.newEcKeyPair()
        val now = clock.instant()
        val certificate = authority.issueServer(keys.public, settings.hostNames, now - CLOCK_SKEW, now + SERVER_CERTIFICATE_LIFETIME)
        val keyStore =
            KeyStore.getInstance("PKCS12").apply {
                load(null, null)
                setKeyEntry(ALIAS, keys.private, PASSWORD.toCharArray(), arrayOf(certificate, authority.certificate))
            }
        val trustStore =
            KeyStore.getInstance("PKCS12").apply {
                load(null, null)
                setCertificateEntry("device-ca", authority.certificate)
            }
        return SSLHostConfig().apply {
            setProtocols("TLSv1.3")
            setCertificateVerification("required")
            setTrustStore(trustStore)
            addCertificate(
                SSLHostConfigCertificate(this, SSLHostConfigCertificate.Type.UNDEFINED).apply {
                    certificateKeystore = keyStore
                    certificateKeystorePassword = PASSWORD
                    certificateKeyPassword = PASSWORD
                    certificateKeyAlias = ALIAS
                },
            )
        }
    }

    private companion object {
        const val ALIAS = "channel"

        /** Only for the keystore in memory, which never leaves the server. */
        const val PASSWORD = "channel"
        val CLOCK_SKEW: Duration = Duration.ofMinutes(5)
        val SERVER_CERTIFICATE_LIFETIME: Duration = Duration.ofDays(365)
    }
}

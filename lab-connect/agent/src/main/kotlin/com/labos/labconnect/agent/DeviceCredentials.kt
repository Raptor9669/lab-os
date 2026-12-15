package com.labos.labconnect.agent

import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.openssl.jcajce.JcaPEMWriter
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import org.bouncycastle.pkcs.jcajce.JcaPKCS10CertificationRequestBuilder
import java.io.ByteArrayInputStream
import java.io.StringWriter
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.cert.CertificateException
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.spec.ECGenParameterSpec
import java.time.Instant
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory

/**
 * The device's key and certificate, and what it trusts the channel's TLS with (ADR-042): the
 * certificate the server gave at enrolment for a server that ends TLS itself, in development; the
 * operating system's trusted CAs otherwise.
 */
internal class DeviceCredentials(
    val keys: KeyPair,
    /** The device's certificate, then the device CA's. */
    val chain: List<X509Certificate>,
    val channelTrust: X509Certificate? = null,
) {
    init {
        require(chain.isNotEmpty()) { "A device has a certificate" }
        require(chain.first().publicKey == keys.public) { "The certificate isn't for the device's key" }
    }

    val certificate: X509Certificate get() = chain.first()

    val expiresAt: Instant get() = certificate.notAfter.toInstant()

    /** For the channel: presents the device's certificate, and checks the server's. */
    fun sslContext(): SSLContext {
        val keyStore = DeviceKeys.keyStore(keys, chain)
        val keyManagers =
            KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(keyStore, DeviceKeys.PASSWORD) }.keyManagers
        val trust =
            channelTrust?.let { certificate ->
                KeyStore.getInstance(DeviceKeys.STORE_TYPE).apply {
                    load(null, null)
                    setCertificateEntry("channel", certificate)
                }
            }
        // A null store means the JDK's own trusted CAs.
        val trustManagers = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply { init(trust) }.trustManagers
        return SSLContext.getInstance("TLS").apply { init(keyManagers, trustManagers, null) }
    }
}

/** The device's keys and the PEM the protocol carries certificates and requests in. */
internal object DeviceKeys {
    const val STORE_TYPE = "PKCS12"
    const val ALIAS = "device"

    /**
     * Not a secret: the key store file is open only to the agent's user, which is what protects
     * the key (guide §11.2). The Windows certificate store comes with the Windows service.
     */
    val PASSWORD = "lab-connect".toCharArray()

    /** A new key pair on P-256, the curve the device CA signs for. */
    fun newKeyPair(): KeyPair = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()

    /** A PKCS #10 request for [keys], signed with them, in PEM. The CA names the device itself. */
    fun certificateRequest(keys: KeyPair): String {
        val signer = JcaContentSignerBuilder("SHA256withECDSA").build(keys.private)
        val request = JcaPKCS10CertificationRequestBuilder(X500Name("CN=Lab Connect agent"), keys.public).build(signer)
        return pem(request)
    }

    /** The certificates in [pem], in order; throws [CertificateException] when it holds none. */
    fun certificates(pem: String): List<X509Certificate> {
        val certificates =
            CertificateFactory
                .getInstance("X.509")
                .generateCertificates(ByteArrayInputStream(pem.toByteArray()))
                .filterIsInstance<X509Certificate>()
        if (certificates.isEmpty()) throw CertificateException("No certificate")
        return certificates
    }

    fun pem(value: Any): String = StringWriter().also { out -> JcaPEMWriter(out).use { it.writeObject(value) } }.toString()

    fun keyStore(
        keys: KeyPair,
        chain: List<X509Certificate>,
    ): KeyStore =
        KeyStore.getInstance(STORE_TYPE).apply {
            load(null, null)
            setKeyEntry(ALIAS, keys.private, PASSWORD, chain.toTypedArray())
        }
}

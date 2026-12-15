package com.labos.labconnect.agent

import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x509.BasicConstraints
import org.bouncycastle.asn1.x509.Extension
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import org.bouncycastle.pkcs.PKCS10CertificationRequest
import org.bouncycastle.pkcs.jcajce.JcaPKCS10CertificationRequest
import org.bouncycastle.util.io.pem.PemReader
import java.io.StringReader
import java.math.BigInteger
import java.security.PublicKey
import java.security.cert.X509Certificate
import java.time.Duration
import java.time.Instant
import java.util.Date
import java.util.UUID

/** A device CA for the agent's tests, as the server's signs device certificates. */
internal class TestCa {
    private val keys = DeviceKeys.newKeyPair()
    private val name = X500Name("CN=Test device CA")

    val certificate: X509Certificate = sign(name, keys.public, Instant.now(), Duration.ofDays(1), isCa = true)

    /** A certificate for [key], valid from now for [lifetime]. */
    fun issue(
        key: PublicKey,
        lifetime: Duration = Duration.ofDays(DAYS),
        device: UUID = UUID.randomUUID(),
    ): X509Certificate = sign(X500Name("CN=$device,O=Lab OS devices"), key, Instant.now(), lifetime, isCa = false)

    /** [key]'s certificate, then the CA's, in PEM. */
    fun chain(
        key: PublicKey,
        lifetime: Duration = Duration.ofDays(DAYS),
    ): String = DeviceKeys.pem(issue(key, lifetime)) + DeviceKeys.pem(certificate)

    private fun sign(
        subject: X500Name,
        key: PublicKey,
        from: Instant,
        lifetime: Duration,
        isCa: Boolean,
    ): X509Certificate {
        val builder =
            JcaX509v3CertificateBuilder(
                name,
                BigInteger.valueOf(System.nanoTime()),
                Date.from(from),
                Date.from(from + lifetime),
                subject,
                key,
            )
                .addExtension(Extension.basicConstraints, true, BasicConstraints(isCa))
        return JcaX509CertificateConverter().getCertificate(builder.build(JcaContentSignerBuilder("SHA256withECDSA").build(keys.private)))
    }

    companion object {
        private const val DAYS = 90L

        /** The key [csr], a certificate request in PEM, is for. */
        fun publicKeyOf(csr: String): PublicKey =
            PemReader(StringReader(csr)).use {
                JcaPKCS10CertificationRequest(PKCS10CertificationRequest(it.readPemObject().content)).publicKey
            }
    }
}

package com.labos.connect.internal.ca

import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x500.X500NameBuilder
import org.bouncycastle.asn1.x500.style.BCStyle
import org.bouncycastle.asn1.x509.BasicConstraints
import org.bouncycastle.asn1.x509.ExtendedKeyUsage
import org.bouncycastle.asn1.x509.Extension
import org.bouncycastle.asn1.x509.GeneralName
import org.bouncycastle.asn1.x509.GeneralNames
import org.bouncycastle.asn1.x509.KeyPurposeId
import org.bouncycastle.asn1.x509.KeyUsage
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509ExtensionUtils
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.ContentSigner
import java.math.BigInteger
import java.security.PublicKey
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.time.Instant
import java.util.Date

/**
 * What every device CA does alike: build the certificate and its extensions. Each CA supplies only
 * the [signer], so a KMS-backed CA differs from the local one in where the key is.
 */
abstract class SigningCertificateAuthority : DeviceCertificateAuthority {
    /** Signs with the CA's key, by ECDSA with SHA-256. */
    protected abstract fun signer(): ContentSigner

    override fun issue(
        publicKey: PublicKey,
        device: DeviceSubject,
        notBefore: Instant,
        notAfter: Instant,
    ): X509Certificate =
        sign(
            subject = deviceName(device),
            publicKey = publicKey,
            notBefore = notBefore,
            notAfter = notAfter,
            purpose = KeyPurposeId.id_kp_clientAuth,
        )

    override fun issueServer(
        publicKey: PublicKey,
        hostNames: List<String>,
        notBefore: Instant,
        notAfter: Instant,
    ): X509Certificate =
        sign(
            subject = X500NameBuilder(BCStyle.INSTANCE).addRDN(BCStyle.CN, hostNames.first()).build(),
            publicKey = publicKey,
            notBefore = notBefore,
            notAfter = notAfter,
            purpose = KeyPurposeId.id_kp_serverAuth,
            names = GeneralNames(hostNames.map(::generalName).toTypedArray()),
        )

    private fun sign(
        subject: X500Name,
        publicKey: PublicKey,
        notBefore: Instant,
        notAfter: Instant,
        purpose: KeyPurposeId,
        names: GeneralNames? = null,
    ): X509Certificate {
        val extensions = JcaX509ExtensionUtils()
        val builder =
            JcaX509v3CertificateBuilder(
                certificate,
                newSerial(),
                Date.from(notBefore),
                Date.from(notAfter),
                subject,
                publicKey,
            ).addExtension(Extension.basicConstraints, true, BasicConstraints(false))
                .addExtension(Extension.keyUsage, true, KeyUsage(KeyUsage.digitalSignature))
                .addExtension(Extension.extendedKeyUsage, false, ExtendedKeyUsage(purpose))
                .addExtension(Extension.subjectKeyIdentifier, false, extensions.createSubjectKeyIdentifier(publicKey))
                .addExtension(Extension.authorityKeyIdentifier, false, extensions.createAuthorityKeyIdentifier(certificate))
        names?.let { builder.addExtension(Extension.subjectAlternativeName, false, it) }
        return JcaX509CertificateConverter().getCertificate(builder.build(signer()))
    }

    private fun generalName(host: String): GeneralName =
        if (host.all { it.isDigit() || it == '.' } || host.contains(':')) {
            GeneralName(GeneralName.iPAddress, host)
        } else {
            GeneralName(GeneralName.dNSName, host)
        }

    companion object {
        /** The organisation every device certificate names, so no other certificate of ours passes as a device's. */
        const val DEVICE_ORGANISATION = "Lab OS devices"
        private const val SERIAL_BITS = 127
        private val random = SecureRandom()

        fun deviceName(device: DeviceSubject): X500Name =
            X500NameBuilder(BCStyle.INSTANCE)
                .addRDN(BCStyle.O, DEVICE_ORGANISATION)
                .addRDN(BCStyle.OU, device.tenantId.toString())
                .addRDN(BCStyle.CN, device.deviceId.toString())
                .build()

        /** A random positive serial of [SERIAL_BITS] bits, as RFC 5280 asks: at most 20 octets, never reused. */
        fun newSerial(): BigInteger = BigInteger(SERIAL_BITS, random).setBit(SERIAL_BITS - 1)
    }
}

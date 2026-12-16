package com.labos.reporting.internal.signing

import eu.europa.esig.dss.model.InMemoryDocument
import eu.europa.esig.dss.model.x509.CertificateToken
import eu.europa.esig.dss.spi.x509.revocation.crl.CRLSource
import eu.europa.esig.dss.spi.x509.revocation.crl.CRLToken
import eu.europa.esig.dss.spi.x509.revocation.crl.ExternalResourcesCRLSource
import eu.europa.esig.dss.spi.x509.revocation.ocsp.OCSPSource
import eu.europa.esig.dss.spi.x509.tsp.KeyEntityTSPSource
import eu.europa.esig.dss.spi.x509.tsp.TSPSource
import org.bouncycastle.asn1.ASN1ObjectIdentifier
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x500.X500NameBuilder
import org.bouncycastle.asn1.x500.style.BCStyle
import org.bouncycastle.asn1.x509.BasicConstraints
import org.bouncycastle.asn1.x509.CRLNumber
import org.bouncycastle.asn1.x509.CRLReason
import org.bouncycastle.asn1.x509.CertificatePolicies
import org.bouncycastle.asn1.x509.ExtendedKeyUsage
import org.bouncycastle.asn1.x509.Extension
import org.bouncycastle.asn1.x509.KeyPurposeId
import org.bouncycastle.asn1.x509.KeyUsage
import org.bouncycastle.asn1.x509.PolicyInformation
import org.bouncycastle.cert.jcajce.JcaX509CRLConverter
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509ExtensionUtils
import org.bouncycastle.cert.jcajce.JcaX509v2CRLBuilder
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import java.math.BigInteger
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.PublicKey
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.Date
import java.util.concurrent.ConcurrentHashMap

/**
 * A stand-in for India's PKI, for development and tests only (ADR-048): a root, a time-stamping
 * authority it certifies, and fresh CRLs on request, with keys in a PKCS #12 file in [directory]
 * made on first use. Its password is no secret, and nothing outside a developer's machine trusts it.
 * It also issues signatories' certificates, as a licensed CA would, for the tests and the local
 * signing helper; these carry the Class 3 policy so the same checks apply as in production.
 */
class LocalSigningPki(
    directory: Path,
    private val clock: Clock,
) : SigningPki {
    private val rootKey: PrivateKey
    private val root: X509Certificate
    private val tsa: KeyEntityTSPSource

    /** Serial numbers revoked since the server started, with when: tests revoke a certificate here. */
    private val revoked = ConcurrentHashMap<BigInteger, Instant>()

    init {
        val file = directory.resolve(FILE)
        if (!Files.exists(file)) create(directory, file)
        val store = KeyStore.getInstance("PKCS12").apply { Files.newInputStream(file).use { load(it, PASSWORD) } }
        rootKey = store.getKey(ROOT, PASSWORD) as PrivateKey
        root = store.getCertificate(ROOT) as X509Certificate
        val tsaCertificate = store.getCertificate(TSA) as X509Certificate
        tsa =
            KeyEntityTSPSource(store.getKey(TSA, PASSWORD) as PrivateKey, tsaCertificate, listOf(tsaCertificate, root)).apply {
                setTsaPolicy(TSA_POLICY)
            }
    }

    override val trustAnchors: List<X509Certificate> get() = listOf(root)
    override val intermediates: List<X509Certificate> get() = emptyList()
    override val ocspSource: OCSPSource? get() = null
    override val tspSource: TSPSource get() = tsa

    /** A CRL the root signs now, listing what [revoke] revoked, for whatever the root issued. */
    override val crlSource: CRLSource =
        object : CRLSource {
            override fun getRevocationToken(
                certificateToken: CertificateToken,
                issuerCertificateToken: CertificateToken,
            ): CRLToken? {
                if (issuerCertificateToken.certificate != root) return null
                val source = ExternalResourcesCRLSource(InMemoryDocument(currentCrl()))
                return source.getRevocationTokens(certificateToken, issuerCertificateToken).firstOrNull() as CRLToken?
            }
        }

    /**
     * A signatory's certificate for [publicKey], in [name], as a licensed CA issues one: for
     * signing, with [policies] (Class 3 by default), valid from [notBefore] to [notAfter].
     */
    fun issueSignatory(
        name: String,
        publicKey: PublicKey,
        notBefore: Instant = clock.instant(),
        notAfter: Instant = clock.instant() + SIGNATORY_LIFETIME,
        policies: List<String> = listOf(SigningProperties.CLASS_3),
        keyUsage: Int = KeyUsage.digitalSignature or KeyUsage.nonRepudiation,
    ): X509Certificate {
        val subject =
            X500NameBuilder(BCStyle.INSTANCE)
                .addRDN(BCStyle.C, "IN")
                .addRDN(BCStyle.O, "Personal")
                .addRDN(BCStyle.CN, name)
                .build()
        val builder =
            JcaX509v3CertificateBuilder(root, newSerial(), Date.from(notBefore), Date.from(notAfter), subject, publicKey)
                .addExtension(Extension.basicConstraints, true, BasicConstraints(false))
                .addExtension(Extension.keyUsage, true, KeyUsage(keyUsage))
                .addExtension(Extension.authorityKeyIdentifier, false, JcaX509ExtensionUtils().createAuthorityKeyIdentifier(root))
                .addExtension(Extension.subjectKeyIdentifier, false, JcaX509ExtensionUtils().createSubjectKeyIdentifier(publicKey))
        if (policies.isNotEmpty()) {
            val information = policies.map { PolicyInformation(ASN1ObjectIdentifier(it)) }.toTypedArray()
            builder.addExtension(Extension.certificatePolicies, false, CertificatePolicies(information))
        }
        return JcaX509CertificateConverter().getCertificate(builder.build(JcaContentSignerBuilder(SIGNATURE).build(rootKey)))
    }

    /** Revokes [certificate] from now on, as its CA would on the signatory's request. */
    fun revoke(certificate: X509Certificate) {
        revoked[certificate.serialNumber] = clock.instant()
    }

    private fun currentCrl(): ByteArray {
        val now = clock.instant()
        val builder =
            JcaX509v2CRLBuilder(root, Date.from(now))
                .setNextUpdate(Date.from(now + CRL_LIFETIME))
                .addExtension(Extension.cRLNumber, false, CRLNumber(BigInteger.valueOf(now.toEpochMilli())))
                .addExtension(Extension.authorityKeyIdentifier, false, JcaX509ExtensionUtils().createAuthorityKeyIdentifier(root))
        revoked.forEach { (serial, at) -> builder.addCRLEntry(serial, Date.from(at), CRLReason.keyCompromise) }
        return JcaX509CRLConverter().getCRL(builder.build(JcaContentSignerBuilder(SIGNATURE).build(rootKey))).encoded
    }

    private fun create(
        directory: Path,
        file: Path,
    ) {
        Files.createDirectories(directory)
        val now = clock.instant()
        val rootKeys = newRsaKeyPair()
        val rootName = name("Lab OS local signing root, for development only")
        val rootCertificate =
            JcaX509v3CertificateBuilder(rootName, newSerial(), Date.from(now), Date.from(now + CA_LIFETIME), rootName, rootKeys.public)
                .addExtension(Extension.basicConstraints, true, BasicConstraints(0))
                .addExtension(Extension.keyUsage, true, KeyUsage(KeyUsage.keyCertSign or KeyUsage.cRLSign))
                .addExtension(Extension.subjectKeyIdentifier, false, JcaX509ExtensionUtils().createSubjectKeyIdentifier(rootKeys.public))
                .build(JcaContentSignerBuilder(SIGNATURE).build(rootKeys.private))
                .let(JcaX509CertificateConverter()::getCertificate)
        val tsaKeys = newRsaKeyPair()
        val tsaCertificate =
            JcaX509v3CertificateBuilder(
                rootCertificate,
                newSerial(),
                Date.from(now),
                Date.from(now + CA_LIFETIME),
                name("Lab OS local time-stamping authority, for development only"),
                tsaKeys.public,
            ).addExtension(Extension.basicConstraints, true, BasicConstraints(false))
                .addExtension(Extension.keyUsage, true, KeyUsage(KeyUsage.digitalSignature))
                .addExtension(Extension.extendedKeyUsage, true, ExtendedKeyUsage(KeyPurposeId.id_kp_timeStamping))
                .addExtension(
                    Extension.authorityKeyIdentifier,
                    false,
                    JcaX509ExtensionUtils().createAuthorityKeyIdentifier(rootCertificate),
                )
                .addExtension(Extension.subjectKeyIdentifier, false, JcaX509ExtensionUtils().createSubjectKeyIdentifier(tsaKeys.public))
                .build(JcaContentSignerBuilder(SIGNATURE).build(rootKeys.private))
                .let(JcaX509CertificateConverter()::getCertificate)
        val store = KeyStore.getInstance("PKCS12").apply { load(null, null) }
        store.setKeyEntry(ROOT, rootKeys.private, PASSWORD, arrayOf(rootCertificate))
        store.setKeyEntry(TSA, tsaKeys.private, PASSWORD, arrayOf(tsaCertificate, rootCertificate))
        // Written whole, then moved into place: a second server starting at once reads one PKI or the other, never half.
        val written = Files.createTempFile(directory, FILE, ".tmp")
        Files.newOutputStream(written).use { store.store(it, PASSWORD) }
        if (!Files.exists(file)) Files.move(written, file, StandardCopyOption.ATOMIC_MOVE) else Files.delete(written)
    }

    private fun name(commonName: String): X500Name =
        X500NameBuilder(BCStyle.INSTANCE).addRDN(BCStyle.C, "IN").addRDN(BCStyle.O, "Lab OS").addRDN(BCStyle.CN, commonName).build()

    companion object {
        private const val FILE = "signing-pki.p12"
        private const val ROOT = "root"
        private const val TSA = "tsa"
        private const val SIGNATURE = "SHA256withRSA"

        /** Under 2.999, the arc ITU-T X.660 keeps for examples: this authority is a stand-in, never a real one. */
        private const val TSA_POLICY = "2.999.1"
        private const val RSA_BITS = 2048
        private const val SERIAL_BITS = 120
        private val PASSWORD = "labos-local-signing-pki".toCharArray()
        private val CA_LIFETIME: Duration = Duration.ofDays(3650)
        private val CRL_LIFETIME: Duration = Duration.ofDays(1)
        private val SIGNATORY_LIFETIME: Duration = Duration.ofDays(730)
        private val random = SecureRandom()

        /** An RSA key pair of 2048 bits, as India's PKI requires of its certificates (CCA-IOG). */
        fun newRsaKeyPair(): KeyPair = KeyPairGenerator.getInstance("RSA").apply { initialize(RSA_BITS, random) }.generateKeyPair()

        private fun newSerial(): BigInteger = BigInteger(SERIAL_BITS, random)
    }
}

package com.labos.labconnect.signer

import org.bouncycastle.asn1.ASN1ObjectIdentifier
import org.bouncycastle.asn1.x500.X500NameBuilder
import org.bouncycastle.asn1.x500.style.BCStyle
import org.bouncycastle.asn1.x509.BasicConstraints
import org.bouncycastle.asn1.x509.CertificatePolicies
import org.bouncycastle.asn1.x509.Extension
import org.bouncycastle.asn1.x509.KeyUsage
import org.bouncycastle.asn1.x509.PolicyInformation
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509ExtensionUtils
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import java.math.BigInteger
import java.nio.file.Files
import java.nio.file.Path
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.PublicKey
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.time.Duration
import java.time.Instant
import java.util.Date

/**
 * DSC tokens for the signing helper's tests: an RSA key and a Class 3 certificate for it, as a
 * licensed CA issues one, kept in a PKCS #12 file whose password stands for the token's PIN.
 */
object TestTokens {
    /** Under 2.16.356.100.2, India's certificate policies: Class 3. */
    const val CLASS_3 = "2.16.356.100.2.3"
    private const val RSA_BITS = 2048
    private const val SERIAL_BITS = 120
    private val random = SecureRandom()

    fun newRsaKeys(): KeyPair = KeyPairGenerator.getInstance("RSA").apply { initialize(RSA_BITS, random) }.generateKeyPair()

    /** A self-signed CA, for tests with no other. */
    fun ca(): Pair<PrivateKey, X509Certificate> {
        val keys = newRsaKeys()
        val name = X500NameBuilder(BCStyle.INSTANCE).addRDN(BCStyle.CN, "Test signing CA").build()
        val builder =
            JcaX509v3CertificateBuilder(
                name,
                serial(),
                Date.from(Instant.now().minusSeconds(60)),
                Date.from(Instant.now() + Duration.ofDays(1)),
                name,
                keys.public,
            )
                .addExtension(Extension.basicConstraints, true, BasicConstraints(true))
                .addExtension(Extension.keyUsage, true, KeyUsage(KeyUsage.keyCertSign or KeyUsage.cRLSign))
        return keys.private to
            JcaX509CertificateConverter().getCertificate(builder.build(JcaContentSignerBuilder("SHA256withRSA").build(keys.private)))
    }

    /** A signatory's certificate for [publicKey] in [name], issued by [issuer] with [issuerKey], as LocalSigningPki issues one. */
    fun signatory(
        name: String,
        publicKey: PublicKey,
        issuerKey: PrivateKey,
        issuer: X509Certificate,
        lifetime: Duration = Duration.ofDays(730),
    ): X509Certificate {
        val subject =
            X500NameBuilder(
                BCStyle.INSTANCE,
            ).addRDN(BCStyle.C, "IN").addRDN(BCStyle.O, "Personal").addRDN(BCStyle.CN, name).build()
        val now = Instant.now().minusSeconds(60)
        val builder =
            JcaX509v3CertificateBuilder(issuer, serial(), Date.from(now), Date.from(now + lifetime), subject, publicKey)
                .addExtension(Extension.basicConstraints, true, BasicConstraints(false))
                .addExtension(Extension.keyUsage, true, KeyUsage(KeyUsage.digitalSignature or KeyUsage.nonRepudiation))
                .addExtension(Extension.authorityKeyIdentifier, false, JcaX509ExtensionUtils().createAuthorityKeyIdentifier(issuer))
                .addExtension(Extension.subjectKeyIdentifier, false, JcaX509ExtensionUtils().createSubjectKeyIdentifier(publicKey))
                .addExtension(
                    Extension.certificatePolicies,
                    false,
                    CertificatePolicies(arrayOf(PolicyInformation(ASN1ObjectIdentifier(CLASS_3)))),
                )
        return JcaX509CertificateConverter().getCertificate(builder.build(JcaContentSignerBuilder("SHA256withRSA").build(issuerKey)))
    }

    /** A PKCS #12 file at [file] holding [keys] and [chain], under [pin]. */
    fun write(
        file: Path,
        keys: KeyPair,
        chain: List<X509Certificate>,
        pin: CharArray,
    ): Path {
        val store = KeyStore.getInstance("PKCS12").apply { load(null, null) }
        store.setKeyEntry("signatory", keys.private, pin, chain.toTypedArray())
        Files.newOutputStream(file).use { store.store(it, pin) }
        return file
    }

    private fun serial(): BigInteger = BigInteger(SERIAL_BITS, random)
}

package com.labos.connect.internal.ca

import org.bouncycastle.asn1.x500.X500NameBuilder
import org.bouncycastle.asn1.x500.style.BCStyle
import org.bouncycastle.asn1.x509.BasicConstraints
import org.bouncycastle.asn1.x509.Extension
import org.bouncycastle.asn1.x509.KeyUsage
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509ExtensionUtils
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.ContentSigner
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.security.KeyPair
import java.security.KeyStore
import java.security.PrivateKey
import java.security.cert.X509Certificate
import java.time.Clock
import java.time.Duration
import java.util.Date

/**
 * A device CA whose key is in a PKCS #12 file in [directory], made on first use (ADR-042). For
 * development and tests only: the file's password is no secret, and production keeps the CA's key
 * in AWS KMS. Keeping the key in a file lets agents enrolled on a developer's machine reconnect
 * after the server restarts.
 */
class LocalDeviceCertificateAuthority(
    directory: Path,
    clock: Clock,
) : SigningCertificateAuthority() {
    private val key: PrivateKey
    override val certificate: X509Certificate

    init {
        val file = directory.resolve(FILE)
        if (!Files.exists(file)) create(directory, file, clock)
        val store = KeyStore.getInstance("PKCS12").apply { Files.newInputStream(file).use { load(it, PASSWORD) } }
        key = store.getKey(ALIAS, PASSWORD) as PrivateKey
        certificate = store.getCertificate(ALIAS) as X509Certificate
    }

    override fun signer(): ContentSigner = JcaContentSignerBuilder(SIGNATURE).build(key)

    private fun create(
        directory: Path,
        file: Path,
        clock: Clock,
    ) {
        Files.createDirectories(directory)
        val keys = Keys.newEcKeyPair()
        val certificate = selfSigned(keys, clock)
        val store = KeyStore.getInstance("PKCS12").apply { load(null, null) }
        store.setKeyEntry(ALIAS, keys.private, PASSWORD, arrayOf(certificate))
        // Written whole, then moved into place: a second server starting at once reads one CA or the other, never half.
        val written = Files.createTempFile(directory, FILE, ".tmp")
        Files.newOutputStream(written).use { store.store(it, PASSWORD) }
        if (!Files.exists(file)) Files.move(written, file, StandardCopyOption.ATOMIC_MOVE) else Files.delete(written)
    }

    private fun selfSigned(
        keys: KeyPair,
        clock: Clock,
    ): X509Certificate {
        val name =
            X500NameBuilder(BCStyle.INSTANCE)
                .addRDN(BCStyle.O, DEVICE_ORGANISATION)
                .addRDN(BCStyle.CN, "Lab OS local device CA, for development only")
                .build()
        val now = clock.instant()
        val builder =
            JcaX509v3CertificateBuilder(name, newSerial(), Date.from(now), Date.from(now + LIFETIME), name, keys.public)
                .addExtension(Extension.basicConstraints, true, BasicConstraints(0))
                .addExtension(Extension.keyUsage, true, KeyUsage(KeyUsage.keyCertSign or KeyUsage.cRLSign))
                .addExtension(Extension.subjectKeyIdentifier, false, JcaX509ExtensionUtils().createSubjectKeyIdentifier(keys.public))
        return JcaX509CertificateConverter().getCertificate(builder.build(JcaContentSignerBuilder(SIGNATURE).build(keys.private)))
    }

    private companion object {
        const val FILE = "device-ca.p12"
        const val ALIAS = "device-ca"
        const val SIGNATURE = "SHA256withECDSA"
        val PASSWORD = "labos-local-device-ca".toCharArray()
        val LIFETIME: Duration = Duration.ofDays(3650)
    }
}

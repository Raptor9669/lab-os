package com.labos.connect.internal.ca

import com.labos.connect.internal.domain.CertificateRequestInvalid
import org.bouncycastle.asn1.sec.SECObjectIdentifiers
import org.bouncycastle.asn1.x9.X9ObjectIdentifiers
import org.bouncycastle.openssl.PEMParser
import org.bouncycastle.operator.OperatorCreationException
import org.bouncycastle.operator.jcajce.JcaContentVerifierProviderBuilder
import org.bouncycastle.pkcs.PKCS10CertificationRequest
import org.bouncycastle.pkcs.PKCSException
import org.bouncycastle.pkcs.jcajce.JcaPKCS10CertificationRequest
import java.io.IOException
import java.io.StringReader
import java.security.PublicKey

/**
 * Reads the PKCS #10 certificate requests devices send (guide §11.2). The device CA signs only
 * the request's key, for a P-256 key whose holder signed the request, so the device proves it has
 * the private key; it ignores the request's subject and names the device itself.
 */
object CertificateRequests {
    private const val MAX_PEM_LENGTH = 16_384

    /** The key [pem] asks a certificate for. Throws [CertificateRequestInvalid] when it isn't a request the CA signs. */
    fun publicKeyOf(pem: String): PublicKey {
        if (pem.length > MAX_PEM_LENGTH) throw CertificateRequestInvalid("it is too long")
        val parsed =
            try {
                PEMParser(StringReader(pem)).use { it.readObject() }
            } catch (_: IOException) {
                null
            }
        val request =
            (parsed as? PKCS10CertificationRequest)?.let(::JcaPKCS10CertificationRequest)
                ?: throw CertificateRequestInvalid("it is not a PKCS #10 request in PEM")
        val algorithm = request.subjectPublicKeyInfo.algorithm
        if (algorithm.algorithm != X9ObjectIdentifiers.id_ecPublicKey || algorithm.parameters != SECObjectIdentifiers.secp256r1) {
            throw CertificateRequestInvalid("its key is not EC on P-256")
        }
        val signed =
            try {
                request.isSignatureValid(JcaContentVerifierProviderBuilder().build(request.subjectPublicKeyInfo))
            } catch (_: OperatorCreationException) {
                false
            } catch (_: PKCSException) {
                false
            }
        if (!signed) throw CertificateRequestInvalid("its signature doesn't check")
        return request.publicKey
    }
}

package com.labos.reporting.internal.signing

import eu.europa.esig.dss.alert.ExceptionOnStatusAlert
import eu.europa.esig.dss.enumerations.DigestAlgorithm
import eu.europa.esig.dss.enumerations.EncryptionAlgorithm
import eu.europa.esig.dss.enumerations.SignatureAlgorithm
import eu.europa.esig.dss.enumerations.SignatureLevel
import eu.europa.esig.dss.model.InMemoryDocument
import eu.europa.esig.dss.model.SignatureValue
import eu.europa.esig.dss.model.ToBeSigned
import eu.europa.esig.dss.model.x509.CertificateToken
import eu.europa.esig.dss.pades.PAdESSignatureParameters
import eu.europa.esig.dss.pades.signature.PAdESService
import eu.europa.esig.dss.spi.validation.CommonCertificateVerifier
import eu.europa.esig.dss.spi.x509.CommonCertificateSource
import eu.europa.esig.dss.spi.x509.CommonTrustedCertificateSource
import java.security.cert.X509Certificate
import java.time.Instant
import java.util.Date

/**
 * PAdES signatures in two steps, as the token signs between them (implementation guide §10.4,
 * ADR-007, ADR-048). [prepare] gives what the signatory's token signs; [embed], given the same
 * document, chain and signing time, checks the token's signature and embeds it, timestamped by the
 * time-stamping service and extended to PAdES-B-LTA with the chain's revocation data and an archive
 * timestamp, so the signature can be verified long after the certificate has expired.
 */
class PadesSigner(
    private val pki: SigningPki,
) {
    private val service =
        PAdESService(
            CommonCertificateVerifier().apply {
                setTrustedCertSources(
                    CommonTrustedCertificateSource().apply {
                        pki.trustAnchors.forEach { addCertificate(CertificateToken(it)) }
                    },
                )
                setAdjunctCertSources(
                    CommonCertificateSource().apply {
                        pki.intermediates.forEach { addCertificate(CertificateToken(it)) }
                    },
                )
                setCrlSource(pki.crlSource)
                pki.ocspSource?.let(::setOcspSource)
                // A long-term signature needs every certificate's revocation data, fresh after signing: never sign without it.
                setAlertOnMissingRevocationData(ExceptionOnStatusAlert())
                setAlertOnRevokedCertificate(ExceptionOnStatusAlert())
                setAlertOnInvalidTimestamp(ExceptionOnStatusAlert())
                setAlertOnExpiredCertificate(ExceptionOnStatusAlert())
            },
        ).apply { setTspSource(pki.tspSource) }

    /** The bytes [chain]'s first certificate signs for [pdf], signed at [signingTime]. */
    fun prepare(
        pdf: ByteArray,
        chain: List<X509Certificate>,
        signingTime: Instant,
    ): ByteArray = service.getDataToSign(InMemoryDocument(pdf), parameters(chain, signingTime)).bytes

    /**
     * [pdf] signed with [signature], the token's signature of what [prepare] gave, as PAdES-B-LTA.
     * Throws [InvalidSignatureValue] when [signature] isn't the certificate's signature of it.
     */
    fun embed(
        pdf: ByteArray,
        chain: List<X509Certificate>,
        signingTime: Instant,
        signature: ByteArray,
    ): ByteArray {
        val document = InMemoryDocument(pdf)
        val parameters = parameters(chain, signingTime)
        val toBeSigned = service.getDataToSign(document, parameters)
        val value = SignatureValue(algorithmOf(chain.first()), signature)
        if (!service.isValidSignatureValue(toBeSigned, value, CertificateToken(chain.first()))) throw InvalidSignatureValue()
        return service.signDocument(document, parameters, value).openStream().use { it.readAllBytes() }
    }

    /** Whether [signature] is [certificate]'s signature of [toBeSigned]: the token's answer, checked before embedding. */
    fun isSignatureOf(
        toBeSigned: ByteArray,
        signature: ByteArray,
        certificate: X509Certificate,
    ): Boolean =
        service.isValidSignatureValue(
            ToBeSigned(toBeSigned),
            SignatureValue(algorithmOf(certificate), signature),
            CertificateToken(certificate),
        )

    private fun parameters(
        chain: List<X509Certificate>,
        signingTime: Instant,
    ) = PAdESSignatureParameters().apply {
        signatureLevel = SignatureLevel.PAdES_BASELINE_LTA
        digestAlgorithm = DigestAlgorithm.SHA256
        signingCertificate = CertificateToken(chain.first())
        certificateChain = chain.map(::CertificateToken)
        bLevel().signingDate = Date.from(signingTime)
        reason = REASON
    }

    private fun algorithmOf(certificate: X509Certificate): SignatureAlgorithm =
        SignatureAlgorithm.getAlgorithm(EncryptionAlgorithm.forKey(certificate.publicKey), DigestAlgorithm.SHA256)

    private companion object {
        const val REASON = "Authorised laboratory report"
    }
}

/** The token's answer isn't the registered certificate's signature of what it was asked to sign. */
class InvalidSignatureValue : RuntimeException("The signature doesn't verify against the signing certificate")

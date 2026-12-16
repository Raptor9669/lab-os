package com.labos.reporting.internal.signing

import eu.europa.esig.dss.model.x509.CertificateToken
import eu.europa.esig.dss.spi.x509.revocation.crl.CRLSource
import eu.europa.esig.dss.spi.x509.revocation.ocsp.OCSPSource
import eu.europa.esig.dss.spi.x509.tsp.TSPSource
import java.io.ByteArrayInputStream
import java.security.cert.CertificateFactory
import java.security.cert.X509CRL
import java.security.cert.X509Certificate

/**
 * Where signing finds trust, revocation data and timestamps (implementation guide §10.4, ADR-048):
 * the CCA's roots, each CA's CRLs and a licensed CA's time-stamping service in production, or a
 * local stand-in for development and tests.
 */
interface SigningPki {
    /** The roots a signatory's certificate must chain to. */
    val trustAnchors: List<X509Certificate>

    /** CA certificates that may sit between a root and a signatory, besides those a chain brings. */
    val intermediates: List<X509Certificate>

    val crlSource: CRLSource

    /** Where OCSP answers come from, or null where only CRLs are used. */
    val ocspSource: OCSPSource?

    val tspSource: TSPSource

    /** [certificate]'s current CRL from [issuer], or null when none can be had. */
    fun crl(
        certificate: X509Certificate,
        issuer: X509Certificate,
    ): X509CRL? =
        crlSource.getRevocationToken(CertificateToken(certificate), CertificateToken(issuer))?.let { token ->
            CertificateFactory.getInstance("X.509").generateCRL(ByteArrayInputStream(token.encoded)) as X509CRL
        }
}

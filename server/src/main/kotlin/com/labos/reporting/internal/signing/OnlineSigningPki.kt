package com.labos.reporting.internal.signing

import eu.europa.esig.dss.service.crl.OnlineCRLSource
import eu.europa.esig.dss.service.http.commons.CommonsDataLoader
import eu.europa.esig.dss.service.http.commons.OCSPDataLoader
import eu.europa.esig.dss.service.http.commons.TimestampDataLoader
import eu.europa.esig.dss.service.ocsp.OnlineOCSPSource
import eu.europa.esig.dss.service.tsp.OnlineTSPSource
import eu.europa.esig.dss.spi.x509.revocation.crl.CRLSource
import eu.europa.esig.dss.spi.x509.revocation.ocsp.OCSPSource
import eu.europa.esig.dss.spi.x509.tsp.TSPSource
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import kotlin.io.path.isRegularFile
import kotlin.io.path.listDirectoryEntries

/**
 * India's PKI as production uses it (implementation guide §10.4, ADR-048): the CCA's roots, which
 * the CCA asks applications to install after checking their thumbprints (CCA-IOG v4.1, Annexure
 * IV), the licensed CAs' certificates, each CA's CRL and OCSP, and a licensed CA's RFC 3161
 * time-stamping service. Revocation data is fetched only for chains that reach a root.
 */
class OnlineSigningPki(
    trustAnchorFolder: Path,
    intermediateFolder: Path?,
    timestampUrl: URI,
) : SigningPki {
    override val trustAnchors: List<X509Certificate> = certificatesIn(trustAnchorFolder)
    override val intermediates: List<X509Certificate> = intermediateFolder?.let(::certificatesIn).orEmpty()
    override val crlSource: CRLSource = OnlineCRLSource(CommonsDataLoader())
    override val ocspSource: OCSPSource = OnlineOCSPSource(OCSPDataLoader())
    override val tspSource: TSPSource = OnlineTSPSource(timestampUrl.toString(), TimestampDataLoader())

    init {
        check(trustAnchors.isNotEmpty()) { "No root certificates in $trustAnchorFolder" }
        trustAnchors.forEach { check(it.basicConstraints >= 0) { "${it.subjectX500Principal} in $trustAnchorFolder is no CA" } }
    }

    private companion object {
        fun certificatesIn(folder: Path): List<X509Certificate> {
            check(Files.isDirectory(folder)) { "$folder is no folder of certificates" }
            val factory = CertificateFactory.getInstance("X.509")
            return folder
                .listDirectoryEntries()
                .filter { it.isRegularFile() && !it.fileName.toString().startsWith(".") }
                .sorted()
                .flatMap { file -> Files.newInputStream(file).use { factory.generateCertificates(it).map { it as X509Certificate } } }
        }
    }
}

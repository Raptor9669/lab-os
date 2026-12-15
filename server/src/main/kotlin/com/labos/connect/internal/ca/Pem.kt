package com.labos.connect.internal.ca

import org.bouncycastle.openssl.jcajce.JcaPEMWriter
import java.io.ByteArrayInputStream
import java.io.StringWriter
import java.security.cert.CertificateException
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate

/** Certificates in PEM, as the protocol and the load balancer's header carry them. */
object Pem {
    /** [certificates], in order, in PEM. */
    fun write(vararg certificates: X509Certificate): String =
        StringWriter().also { out -> JcaPEMWriter(out).use { writer -> certificates.forEach(writer::writeObject) } }.toString()

    /** The certificates in [pem], in order; none when it holds none or isn't PEM. */
    fun certificates(pem: String): List<X509Certificate> =
        try {
            CertificateFactory
                .getInstance("X.509")
                .generateCertificates(ByteArrayInputStream(pem.toByteArray()))
                .filterIsInstance<X509Certificate>()
        } catch (_: CertificateException) {
            emptyList()
        }
}

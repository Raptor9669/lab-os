package com.labos.connect.internal.ca

import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.openssl.jcajce.JcaPEMWriter
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import org.bouncycastle.pkcs.jcajce.JcaPKCS10CertificationRequestBuilder
import java.io.StringWriter
import java.security.KeyPair

/** Certificate requests as an agent makes them, for tests. */
internal object TestCertificateRequests {
    /** A PKCS #10 request for [keys], signed with them, in PEM. */
    fun of(
        keys: KeyPair,
        signature: String = "SHA256withECDSA",
    ): String {
        val signer = JcaContentSignerBuilder(signature).build(keys.private)
        val request = JcaPKCS10CertificationRequestBuilder(X500Name("CN=Lab Connect agent"), keys.public).build(signer)
        return StringWriter().also { out -> JcaPEMWriter(out).use { it.writeObject(request) } }.toString()
    }
}

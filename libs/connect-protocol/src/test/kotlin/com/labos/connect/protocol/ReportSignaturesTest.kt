package com.labos.connect.protocol

import com.labos.testkit.Verifies
import io.kotest.assertions.withClue
import io.kotest.matchers.shouldBe
import org.bouncycastle.asn1.ASN1Encoding
import org.bouncycastle.asn1.BERSequence
import org.bouncycastle.asn1.BERSet
import org.bouncycastle.asn1.DEROctetString
import org.bouncycastle.asn1.DERSequence
import org.bouncycastle.asn1.DERSet
import org.bouncycastle.asn1.DERUTF8String
import org.bouncycastle.asn1.cms.CMSAttributes
import org.bouncycastle.asn1.cms.CMSObjectIdentifiers
import org.bouncycastle.asn1.oiw.OIWObjectIdentifiers
import org.bouncycastle.asn1.pkcs.PKCSObjectIdentifiers
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import org.bouncycastle.pkcs.jcajce.JcaPKCS10CertificationRequestBuilder
import org.junit.jupiter.api.Test
import java.math.BigInteger
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.cert.X509Certificate
import java.time.Duration
import java.time.Instant
import java.util.Date

/** What a signing helper lets its token sign (ADR-108). PadesSignerTest checks it against what the server prepares. */
@Verifies("REQ-REPT-010")
class ReportSignaturesTest {
    private val keys = newKeys()
    private val certificate = certificate("CN=Fixture Signatory", keys)
    private val report = TestReports.attributes(certificate)

    @Test
    fun `what PAdES signs of a document is signed with the certificate it names`() {
        ReportSignatures.isToBeSigned(TestReports.encoded(report), certificate) shouldBe true
        ReportSignatures.isToBeSigned(TestReports.encoded(report - CMSAttributes.cmsAlgorithmProtect), certificate) shouldBe true
        ReportSignatures.isToBeSigned(TestReports.encoded(report), certificate("CN=Another", keys)) shouldBe false
    }

    @Test
    fun `nothing else is signed`() {
        val signer = JcaContentSignerBuilder("SHA256withECDSA").build(keys.private)
        val request = JcaPKCS10CertificationRequestBuilder(X500Name("CN=Someone"), keys.public).build(signer)
        val signingCertificate = PKCSObjectIdentifiers.id_aa_signingCertificateV2
        val attribute = DERSet.getInstance(TestReports.encoded(report)).getObjectAt(0)

        mapOf(
            "no bytes" to byteArrayOf(),
            "a sign-in challenge" to "a server's challenge".toByteArray(),
            "a certificate" to certificate.tbsCertificate,
            "a certificate request" to request.toASN1Structure().certificationRequestInfo.encoded,
            "an empty set" to DERSet().encoded,
            "a sequence" to DERSequence(attribute).encoded,
            "more after it" to TestReports.encoded(report) + 0,
            "not DER" to BERSet.getInstance(TestReports.encoded(report)).let { BERSet(it.toArray()).getEncoded(ASN1Encoding.BER) },
            "no digest" to TestReports.encoded(report - CMSAttributes.messageDigest),
            "no certificate" to TestReports.encoded(report - signingCertificate),
            "a time besides" to TestReports.encoded(report + (CMSAttributes.signingTime to DERUTF8String("now"))),
            "a time instead" to
                TestReports.encoded(report - CMSAttributes.contentType + (CMSAttributes.signingTime to DERUTF8String("now"))),
            "a timestamp's type" to TestReports.encoded(report + (CMSAttributes.contentType to PKCSObjectIdentifiers.id_ct_TSTInfo)),
            "a short digest" to TestReports.encoded(report + (CMSAttributes.messageDigest to DEROctetString(ByteArray(20)))),
            "a digest of another kind" to TestReports.encoded(report + (CMSAttributes.messageDigest to CMSObjectIdentifiers.data)),
            "a digest by a weaker algorithm" to
                TestReports.encoded(report + (CMSAttributes.cmsAlgorithmProtect to TestReports.algorithms(OIWObjectIdentifiers.idSHA1))),
            "a certificate of another kind" to TestReports.encoded(report + (signingCertificate to BERSequence())),
        ).forEach { (what, data) -> withClue(what) { ReportSignatures.isToBeSigned(data, certificate) shouldBe false } }
    }

    private fun newKeys(): KeyPair = KeyPairGenerator.getInstance("EC").apply { initialize(256) }.generateKeyPair()

    private fun certificate(
        name: String,
        keys: KeyPair,
    ): X509Certificate {
        val now = Instant.now()
        val subject = X500Name(name)
        val until = Date.from(now + Duration.ofDays(1))
        val builder = JcaX509v3CertificateBuilder(subject, BigInteger.ONE, Date.from(now), until, subject, keys.public)
        return JcaX509CertificateConverter().getCertificate(builder.build(JcaContentSignerBuilder("SHA256withECDSA").build(keys.private)))
    }
}

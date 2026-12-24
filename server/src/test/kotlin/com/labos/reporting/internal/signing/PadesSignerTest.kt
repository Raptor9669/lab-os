package com.labos.reporting.internal.signing

import com.labos.connect.protocol.ReportSignatures
import com.labos.testkit.Verifies
import eu.europa.esig.dss.enumerations.Indication
import eu.europa.esig.dss.enumerations.SignatureLevel
import eu.europa.esig.dss.model.InMemoryDocument
import eu.europa.esig.dss.model.x509.CertificateToken
import eu.europa.esig.dss.spi.validation.CommonCertificateVerifier
import eu.europa.esig.dss.spi.x509.CommonTrustedCertificateSource
import eu.europa.esig.dss.validation.SignedDocumentValidator
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayOutputStream
import java.nio.file.Path
import java.security.KeyPair
import java.security.Signature
import java.time.Clock
import java.time.Instant

/**
 * The two steps of signing with the local PKI standing in for India's (ADR-048): what the token
 * signs, then the signature embedded as PAdES-B-LTA, which a relying party validates.
 */
class PadesSignerTest {
    @TempDir
    lateinit var directory: Path

    private val pki by lazy { LocalSigningPki(directory, Clock.systemUTC()) }
    private val signer by lazy { PadesSigner(pki) }
    private val keys: KeyPair = LocalSigningPki.newRsaKeyPair()

    @Test
    fun `a token's signature of what was prepared is embedded as a long-term signature a relying party accepts`() {
        val certificate = pki.issueSignatory("FIXTURE SIGNATORY", keys.public, notBefore = Instant.now().minusSeconds(HOUR))
        val signedAt = Instant.now().minusSeconds(1)
        val pdf = blankPdf()

        val toBeSigned = signer.prepare(pdf, listOf(certificate), signedAt)
        val signed = signer.embed(pdf, listOf(certificate), signedAt, sign(toBeSigned))

        val validator =
            SignedDocumentValidator.fromDocument(InMemoryDocument(signed)).apply {
                setCertificateVerifier(
                    CommonCertificateVerifier().apply {
                        setTrustedCertSources(
                            CommonTrustedCertificateSource().apply { pki.trustAnchors.forEach { addCertificate(CertificateToken(it)) } },
                        )
                        setCrlSource(pki.crlSource)
                    },
                )
            }
        val report = validator.validateDocument().simpleReport
        report.signatureIdList shouldHaveSize 1
        val id = report.firstSignatureId
        report.getSignatureFormat(id) shouldBe SignatureLevel.PAdES_BASELINE_LTA
        report.getIndication(id) shouldBe Indication.TOTAL_PASSED
        report.getSignedBy(id) shouldBe "FIXTURE SIGNATORY"
    }

    @Test
    fun `an answer that isn't the certificate's signature of what was prepared is refused`() {
        val certificate = pki.issueSignatory("FIXTURE SIGNATORY", keys.public, notBefore = Instant.now().minusSeconds(HOUR))
        val signedAt = Instant.now()
        val pdf = blankPdf()
        val toBeSigned = signer.prepare(pdf, listOf(certificate), signedAt)

        shouldThrow<InvalidSignatureValue> { signer.embed(pdf, listOf(certificate), signedAt, sign(toBeSigned + 0)) }
        shouldThrow<InvalidSignatureValue> { signer.embed(pdf, listOf(certificate), signedAt.plusSeconds(1), sign(toBeSigned)) }
        signer.isSignatureOf(toBeSigned, sign(toBeSigned), certificate) shouldBe true
    }

    @Test
    @Verifies("REQ-REPT-010")
    fun `what is prepared is what a signing helper lets its token sign, for that certificate only`() {
        val certificate = pki.issueSignatory("FIXTURE SIGNATORY", keys.public, notBefore = Instant.now().minusSeconds(HOUR))
        val another = pki.issueSignatory("ANOTHER SIGNATORY", keys.public, notBefore = Instant.now().minusSeconds(HOUR))

        val toBeSigned = signer.prepare(blankPdf(), listOf(certificate), Instant.now())

        ReportSignatures.isToBeSigned(toBeSigned, certificate) shouldBe true
        ReportSignatures.isToBeSigned(toBeSigned, another) shouldBe false
    }

    private fun sign(data: ByteArray): ByteArray =
        Signature.getInstance("SHA256withRSA").run {
            initSign(keys.private)
            update(data)
            sign()
        }

    private fun blankPdf(): ByteArray =
        PDDocument().use { document ->
            document.addPage(PDPage())
            ByteArrayOutputStream().also(document::save).toByteArray()
        }

    private companion object {
        const val HOUR = 3600L
    }
}

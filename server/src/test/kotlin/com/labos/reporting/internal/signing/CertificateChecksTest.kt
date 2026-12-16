package com.labos.reporting.internal.signing

import com.labos.testkit.Verifies
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import org.bouncycastle.asn1.x509.KeyUsage
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import java.time.Clock
import java.time.Duration
import java.time.Instant

/** The checks a signatory's certificate passes before it signs (ADR-048), with the local PKI as India's. */
@Verifies("REQ-REPT-007")
class CertificateChecksTest {
    @TempDir
    lateinit var directory: Path

    @TempDir
    lateinit var elsewhere: Path

    private val now: Instant = Instant.now()
    private val pki by lazy { LocalSigningPki(directory, Clock.systemUTC()) }
    private val checks by lazy { CertificateChecks(pki, setOf(SigningProperties.CLASS_3)) }
    private val key = LocalSigningPki.newRsaKeyPair().public

    private fun issue(
        name: String = "VERMA SUNITA",
        notBefore: Instant = now - DAY,
        notAfter: Instant = now + DAY,
        policies: List<String> = listOf(SigningProperties.CLASS_3),
        usage: Int = KeyUsage.digitalSignature or KeyUsage.nonRepudiation,
    ) = pki.issueSignatory(name, key, notBefore, notAfter, policies, usage)

    private fun problem(
        certificate: java.security.cert.X509Certificate,
        name: String = "Dr Sunita Verma",
        at: Instant = now,
    ) = (checks.check(listOf(certificate), name, at) as? CertificateChecks.Result.Refused)?.problem

    @Test
    fun `a Class 3 signing certificate in the registered name, chaining to a trusted root, passes`() {
        val certificate = issue()
        val result = checks.check(listOf(certificate), "Dr. Sunita  Verma", now)
        result.shouldBeInstanceOf<CertificateChecks.Result.Passed>()
        result.certificate.chain shouldBe listOf(certificate)
    }

    @Test
    fun `a certificate outside its validity, revoked, or from an untrusted root is refused`() {
        problem(issue(notAfter = now - Duration.ofMinutes(1))) shouldBe CertificateProblem.NOT_VALID_NOW
        problem(issue(notBefore = now + DAY)) shouldBe CertificateProblem.NOT_VALID_NOW
        val revoked = issue().also(pki::revoke)
        // A CRL names when each certificate was revoked; checked at a time before that, it was still good.
        problem(revoked, at = Instant.now()) shouldBe CertificateProblem.REVOKED
        val stranger = LocalSigningPki(elsewhere, Clock.systemUTC()).issueSignatory("VERMA SUNITA", key, now - DAY, now + DAY)
        problem(stranger) shouldBe CertificateProblem.UNTRUSTED
    }

    @Test
    fun `only a person's Class 3 certificate for digital signatures signs`() {
        problem(issue(policies = listOf("2.16.356.100.2.2"))) shouldBe CertificateProblem.POLICY_NOT_ACCEPTED
        problem(issue(policies = emptyList())) shouldBe CertificateProblem.POLICY_NOT_ACCEPTED
        problem(issue(usage = KeyUsage.keyEncipherment)) shouldBe CertificateProblem.NOT_FOR_SIGNING
        problem(issue(policies = listOf(SigningProperties.CLASS_3, CertificateChecks.DOCUMENT_SIGNER_POLICY))) shouldBe
            CertificateProblem.DOCUMENT_SIGNER
    }

    @Test
    fun `the certificate's name is the registered one's words in any order, without a title`() {
        problem(issue(name = "Sunita Verma")) shouldBe null
        problem(issue(name = "SUNITA K VERMA")) shouldBe CertificateProblem.NAME_MISMATCH
        CertificateChecks.sameName("VERMA SUNITA", "Dr Sunita Verma") shouldBe true
        CertificateChecks.sameName("SUNITA VERMA", "Dr Sunita Varma") shouldBe false
        CertificateChecks.sameName("", "Dr") shouldBe false
    }

    private companion object {
        val DAY: Duration = Duration.ofDays(1)
    }
}

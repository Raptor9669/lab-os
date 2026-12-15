package com.labos.connect.internal.ca

import com.labos.connect.internal.domain.CertificateRequestInvalid
import com.labos.platform.DeviceId
import com.labos.platform.TenantId
import com.labos.testkit.Verifies
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import java.security.KeyPairGenerator
import java.security.spec.ECGenParameterSpec
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID

/** The device CA, and the checks a device's certificate and certificate requests go through (ADR-042). */
@Verifies("REQ-CONN-001", "REQ-CONN-002")
internal class DeviceCertificatesTest {
    @TempDir
    lateinit var directory: Path

    private val clock = Clock.fixed(NOW, ZoneOffset.UTC)

    @Test
    fun `a certificate the device CA issued names the device and its lab`() {
        val authority = LocalDeviceCertificateAuthority(directory, clock)
        val subject = DeviceSubject(TenantId(UUID.randomUUID()), DeviceId(UUID.randomUUID()))
        val certificate = authority.issue(requestedKey(), subject, NOW, NOW + LIFETIME)

        DeviceCertificates(authority).subjectOf(certificate, NOW + Duration.ofDays(1)) shouldBe subject
        certificate.serial() shouldBe certificate.serialNumber.toString(HEX)
        certificate.extendedKeyUsage shouldBe listOf(CLIENT_AUTH)
    }

    @Test
    fun `the CA is kept in its folder, so devices it enrolled reconnect after a restart`() {
        val first = LocalDeviceCertificateAuthority(directory, clock)
        val subject = DeviceSubject(TenantId(UUID.randomUUID()), DeviceId(UUID.randomUUID()))
        val certificate = first.issue(Keys.newEcKeyPair().public, subject, NOW, NOW + LIFETIME)

        val restarted = LocalDeviceCertificateAuthority(directory, clock)
        restarted.certificate shouldBe first.certificate
        DeviceCertificates(restarted).subjectOf(certificate, NOW) shouldBe subject
    }

    @Test
    fun `a certificate out of its dates, from another CA, or not a device's is refused`() {
        val authority = LocalDeviceCertificateAuthority(directory, clock)
        val certificates = DeviceCertificates(authority)
        val subject = DeviceSubject(TenantId(UUID.randomUUID()), DeviceId(UUID.randomUUID()))
        val certificate = authority.issue(Keys.newEcKeyPair().public, subject, NOW, NOW + LIFETIME)

        certificates.subjectOf(certificate, NOW - Duration.ofSeconds(1)) shouldBe null
        certificates.subjectOf(certificate, NOW + LIFETIME + Duration.ofSeconds(1)) shouldBe null
        val other = LocalDeviceCertificateAuthority(directory.resolve("other"), clock)
        certificates.subjectOf(other.issue(Keys.newEcKeyPair().public, subject, NOW, NOW + LIFETIME), NOW) shouldBe null
        val server = authority.issueServer(Keys.newEcKeyPair().public, listOf("localhost"), NOW, NOW + LIFETIME)
        certificates.subjectOf(server, NOW) shouldBe null
        certificates.subjectOf(authority.certificate, NOW) shouldBe null
    }

    @Test
    fun `a certificate request is taken only for a P-256 key it is signed with`() {
        CertificateRequests.publicKeyOf(TestCertificateRequests.of(Keys.newEcKeyPair())).algorithm shouldBe "EC"

        val rsa = KeyPairGenerator.getInstance("RSA").apply { initialize(RSA_BITS) }.generateKeyPair()
        val p384 = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp384r1")) }.generateKeyPair()
        listOf(
            TestCertificateRequests.of(rsa, "SHA256withRSA"),
            TestCertificateRequests.of(p384, "SHA384withECDSA"),
            "not a request",
            listOf("-----BEGIN CERTIFICATE REQUEST-----", "AAAA", "-----END CERTIFICATE REQUEST-----").joinToString("\n"),
            "x".repeat(TOO_LONG),
        ).forEach { request -> shouldThrow<CertificateRequestInvalid> { CertificateRequests.publicKeyOf(request) } }
    }

    private fun requestedKey() = CertificateRequests.publicKeyOf(TestCertificateRequests.of(Keys.newEcKeyPair()))

    private companion object {
        val NOW: Instant = Instant.parse("2026-12-15T05:00:00Z")
        val LIFETIME: Duration = Duration.ofDays(90)
        const val CLIENT_AUTH = "1.3.6.1.5.5.7.3.2"
        const val HEX = 16
        const val RSA_BITS = 2048
        const val TOO_LONG = 20_000
    }
}

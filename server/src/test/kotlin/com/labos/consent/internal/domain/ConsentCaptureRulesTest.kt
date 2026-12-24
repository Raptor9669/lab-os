package com.labos.consent.internal.domain

import com.labos.identity.PatientId
import com.labos.integration.MessageChannel
import com.labos.integration.MessageNames
import com.labos.platform.OneTimeCode
import com.labos.testkit.Verifies
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import org.junit.jupiter.api.Test
import java.time.Instant
import java.util.UUID

@Verifies("REQ-CONS-003")
internal class ConsentCaptureRulesTest {
    @Test
    fun `a code is right only while unused, unexpired and under five wrong tries`() {
        val id = UUID.randomUUID()
        val check =
            MobileCheck(
                id = id,
                patientId = PatientId(UUID.randomUUID()),
                channel = MessageChannel.SMS,
                mobile = "6000000001",
                relationship = "self",
                codeHash = OneTimeCode.hash(id, "123456"),
                sentAt = SENT,
                expiresAt = SENT + OneTimeCode.VALIDITY,
                failedAttempts = 0,
                verifiedAt = null,
                used = false,
                invitationId = null,
            )
        val now = SENT.plusSeconds(60)

        check.attempt("123456", now) shouldBe CodeAttempt.RIGHT
        check.attempt("654321", now) shouldBe CodeAttempt.WRONG
        check.attempt("123456", check.expiresAt) shouldBe CodeAttempt.EXPIRED
        check.copy(failedAttempts = 5).attempt("123456", now) shouldBe CodeAttempt.LOCKED
        check.copy(used = true, failedAttempts = 5).attempt("123456", check.expiresAt) shouldBe CodeAttempt.USED
        check.toString() shouldBe "MobileCheck(id=$id, patientId=${check.patientId}, channel=SMS, mobile=******0001)"
    }

    @Test
    fun `the same code hashes differently on two checks`() {
        OneTimeCode.hash(UUID.randomUUID(), "123456") shouldNotBe OneTimeCode.hash(UUID.randomUUID(), "123456")
        OneTimeCode.FORMAT.matches(OneTimeCode.generate()) shouldBe true
    }

    @Test
    fun `a lab is named in a message without its legal form, in at most thirty characters`() {
        MessageNames.labName("Demo Diagnostics Private Limited") shouldBe "Demo Diagnostics"
        MessageNames.labName("Sharma Pathology Pvt. Ltd.") shouldBe "Sharma Pathology"
        MessageNames.labName("Care Labs LLP") shouldBe "Care Labs"
        MessageNames.labName("Limited") shouldBe "Limited"
        MessageNames.labName("Shri Ganesh Advanced Diagnostic and Research Centre") shouldBe "Shri Ganesh Advanced…"
        MessageNames.labName("Pathologyandmicrobiologyreferencecentre") shouldBe "Pathologyandmicrobiologyrefer…"
    }

    @Test
    fun `a purpose is given while a record is open, declined once asked, otherwise not asked`() {
        val patient = PatientId(UUID.randomUUID())
        val later = SENT.plusSeconds(3600)

        val consents =
            PatientConsents.of(
                patientId = patient,
                child = false,
                currentPurposes = listOf("testing-and-reporting", "reminders", "abdm-sharing"),
                open = listOf(OpenConsent("testing-and-reporting", later, 2), OpenConsent("report-by-sms", SENT, 1)),
                captures =
                    listOf(
                        CaptureSummary(SENT, 1, setOf("testing-and-reporting", "report-by-sms", "reminders")),
                        CaptureSummary(later, 2, setOf("testing-and-reporting", "reminders")),
                    ),
                withdrawn = emptyList(),
                lastCapture = null,
            )

        consents.purposes shouldBe
            listOf(
                PurposeConsent("testing-and-reporting", ConsentStatus.GIVEN, later, 2),
                PurposeConsent("reminders", ConsentStatus.DECLINED, later, 2),
                PurposeConsent("abdm-sharing", ConsentStatus.NOT_ASKED, null, null),
                PurposeConsent("report-by-sms", ConsentStatus.GIVEN, SENT, 1),
            )
    }

    private companion object {
        val SENT: Instant = Instant.parse("2026-12-14T05:00:00Z")
    }
}

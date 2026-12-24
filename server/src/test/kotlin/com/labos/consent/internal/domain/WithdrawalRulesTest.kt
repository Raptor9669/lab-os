package com.labos.consent.internal.domain

import com.labos.identity.PatientId
import com.labos.testkit.Verifies
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.time.Instant
import java.util.UUID

@Verifies("REQ-CONS-005")
internal class WithdrawalRulesTest {
    private val patient = PatientId(UUID.randomUUID())

    @Test
    fun `a withdrawn purpose stands withdrawn until the patient is asked again`() {
        val withdrawnAt = ASKED.plusSeconds(3600)
        val askedAgain = withdrawnAt.plusSeconds(3600)
        val purposes = listOf("testing-and-reporting", "report-by-sms", "reminders")
        val firstCapture = CaptureSummary(ASKED, 1, purposes.toSet())
        val withdrawn = listOf(WithdrawnConsent("report-by-sms", withdrawnAt, 1), WithdrawnConsent("reminders", withdrawnAt, 1))

        val consents =
            PatientConsents.of(
                patientId = patient,
                child = false,
                currentPurposes = purposes,
                open = listOf(OpenConsent("testing-and-reporting", ASKED, 1), OpenConsent("reminders", askedAgain, 2)),
                captures = listOf(firstCapture, CaptureSummary(askedAgain, 2, setOf("reminders"))),
                withdrawn = withdrawn,
                lastCapture = null,
            )

        consents.purposes shouldBe
            listOf(
                PurposeConsent("testing-and-reporting", ConsentStatus.GIVEN, ASKED, 1),
                PurposeConsent("report-by-sms", ConsentStatus.WITHDRAWN, withdrawnAt, 1),
                PurposeConsent("reminders", ConsentStatus.GIVEN, askedAgain, 2),
            )

        val declinedLater =
            PatientConsents.of(
                patientId = patient,
                child = false,
                currentPurposes = purposes,
                open = emptyList(),
                captures = listOf(firstCapture, CaptureSummary(askedAgain, 2, purposes.toSet())),
                withdrawn = withdrawn,
                lastCapture = null,
            )
        declinedLater.purposes.map { it.status } shouldBe List(3) { ConsentStatus.DECLINED }
    }

    @Test
    @Verifies("REQ-CONS-012")
    fun `a withdrawal on another of the person's records ends what was given before it, and nothing given after`() {
        val withdrawnAt = ASKED.plusSeconds(3600)
        val standing = { given: Instant? ->
            PatientConsents
                .of(
                    patientId = patient,
                    child = false,
                    currentPurposes = listOf("reminders"),
                    open = listOfNotNull(given?.let { OpenConsent("reminders", it, 2) }),
                    captures = listOfNotNull(given?.let { CaptureSummary(it, 2, setOf("reminders")) }),
                    withdrawn = listOf(WithdrawnConsent("reminders", withdrawnAt, 1, onOtherRecord = true)),
                    lastCapture = null,
                ).purposes
                .single()
        }
        val withdrawn = PurposeConsent("reminders", ConsentStatus.WITHDRAWN, withdrawnAt, 1, onOtherRecord = true)

        standing(ASKED) shouldBe withdrawn
        standing(null) shouldBe withdrawn
        val later = withdrawnAt.plusSeconds(1)
        standing(later) shouldBe PurposeConsent("reminders", ConsentStatus.GIVEN, later, 2)
    }

    @Test
    fun `staff record a withdrawal at the desk, and a patient makes one on the web through a link`() {
        val staff = UUID.randomUUID()
        val link = UUID.randomUUID()

        withdrawal(WithdrawalChannel.DESK, by = staff, link = null).purposes shouldBe listOf("reminders")
        withdrawal(WithdrawalChannel.WEB, by = null, link = link).privacyLinkId shouldBe link
        shouldThrow<IllegalArgumentException> { withdrawal(WithdrawalChannel.DESK, by = null, link = null) }
        shouldThrow<IllegalArgumentException> { withdrawal(WithdrawalChannel.WEB, by = staff, link = link) }
        shouldThrow<IllegalArgumentException> { withdrawal(WithdrawalChannel.WEB, by = null, link = null) }
        shouldThrow<IllegalArgumentException> { withdrawal(WithdrawalChannel.DESK, by = staff, link = null, purposes = emptyList()) }
    }

    @Test
    fun `a privacy link opens its page for a year`() {
        val link = PrivacyLink(UUID.randomUUID(), patient, ASKED, ASKED + PrivacyLink.LIFETIME)

        link.isOpen(ASKED.plusSeconds(364L * 24 * 3600)) shouldBe true
        link.isOpen(ASKED + PrivacyLink.LIFETIME) shouldBe false
    }

    private fun withdrawal(
        channel: WithdrawalChannel,
        by: UUID?,
        link: UUID?,
        purposes: List<String> = listOf("reminders"),
    ) = Withdrawal(UUID.randomUUID(), patient, channel, ASKED, by, link, purposes)

    private companion object {
        val ASKED: Instant = Instant.parse("2026-12-14T05:00:00Z")
    }
}

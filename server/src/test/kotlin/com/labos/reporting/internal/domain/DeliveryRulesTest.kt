package com.labos.reporting.internal.domain

import com.labos.identity.PatientId
import com.labos.integration.MessageChannel
import com.labos.integration.MessageId
import com.labos.platform.OneTimeCode
import com.labos.reporting.ReportId
import com.labos.reporting.ReportVersionId
import com.labos.reporting.internal.web.LinkForm
import com.labos.testkit.Verifies
import com.labos.testkit.synthetic.SyntheticPeople
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.util.UUID

/** The rules of report links (REQ-REPT-013, implementation guide §10.6): locks, openings and codes. */
@Verifies("REQ-REPT-013")
internal class DeliveryRulesTest {
    private val now = Instant.parse("2026-12-17T09:00:00Z")

    @Test
    fun `the fifth wrong try in a row locks the link for an hour and starts the count again`() {
        var delivery = delivery()
        repeat(Delivery.MAX_FAILED_CHECKS - 1) { tries ->
            val failure = delivery.failedCheck(now)
            failure shouldBe Delivery.CheckFailure(tries + 1, null, 0)
            delivery = delivery.copy(failedChecks = failure.failedChecks)
        }
        val locking = delivery.failedCheck(now)
        locking shouldBe Delivery.CheckFailure(0, now + Duration.ofHours(1), 1)

        val locked = delivery.copy(failedChecks = 0, lockedUntil = locking.lockedUntil, locks = locking.locks)
        locked.lockedAt(now + Duration.ofMinutes(59)) shouldBe true
        locked.lockedAt(now + Duration.ofHours(1)) shouldBe false
        locked.closed shouldBe false
    }

    @Test
    fun `the third lock since the link last opened closes it for as long as it lives`() {
        val twice = delivery().copy(failedChecks = Delivery.MAX_FAILED_CHECKS - 1, locks = Delivery.MAX_LOCKS - 1)

        val closing = twice.failedCheck(now)
        closing shouldBe Delivery.CheckFailure(0, twice.expiresAt, Delivery.MAX_LOCKS)

        val closed = twice.copy(failedChecks = 0, lockedUntil = closing.lockedUntil, locks = closing.locks)
        closed.closed shouldBe true
        closed.lockedAt(twice.expiresAt.minusSeconds(1)) shouldBe true
        // A wrong try that doesn't lock keeps the count of locks.
        delivery().copy(locks = 2).failedCheck(now) shouldBe Delivery.CheckFailure(1, null, 2)
    }

    @Test
    fun `an opening lets the patient in only with its secret, for a few minutes`() {
        val secret = Openings.issue()
        Openings.FORMAT.matches(secret) shouldBe true
        val opened = delivery().copy(opening = Delivery.Opening(Openings.hash(secret), now + Openings.LIFETIME))

        opened.openedBy(secret, now + Duration.ofMinutes(14)) shouldBe true
        opened.openedBy(secret, now + Openings.LIFETIME) shouldBe false
        opened.openedBy(Openings.issue(), now) shouldBe false
        delivery().openedBy(secret, now) shouldBe false
    }

    @Test
    fun `a link opens until it expires`() {
        val delivery = delivery()
        delivery.opensAt(delivery.expiresAt.minusSeconds(1)) shouldBe true
        delivery.opensAt(delivery.expiresAt) shouldBe false
    }

    @Test
    fun `a code opens the link once, within ten minutes and five tries`() {
        val id = UUID.randomUUID()
        val code =
            DeliveryCode(
                id,
                UUID.randomUUID(),
                OneTimeCode.hash(id, "123456"),
                MessageId(UUID.randomUUID()),
                now,
                now + OneTimeCode.VALIDITY,
                0,
                null,
            )

        code.attempt("123456", now) shouldBe CodeOutcome.RIGHT
        code.attempt("654321", now) shouldBe CodeOutcome.WRONG
        code.attempt("123456", now + OneTimeCode.VALIDITY) shouldBe CodeOutcome.EXPIRED
        code.copy(failedAttempts = OneTimeCode.MAX_FAILED_ATTEMPTS).attempt("123456", now) shouldBe CodeOutcome.LOCKED
        code.copy(verifiedAt = now).attempt("123456", now) shouldBe CodeOutcome.USED
        code.usableAt(now) shouldBe true
        code.copy(verifiedAt = now).usableAt(now) shouldBe false
    }

    @Test
    fun `a lab's links open for 1 to 90 days, 30 unless it says otherwise`() {
        DeliverySettings.DEFAULT shouldBe DeliverySettings(automatic = true, linkDays = 30, version = 0)
        shouldThrow<IllegalArgumentException> { DeliverySettings(automatic = true, linkDays = 0, version = 1) }
        shouldThrow<IllegalArgumentException> { DeliverySettings(automatic = true, linkDays = 91, version = 1) }
    }

    @Test
    @Verifies("REQ-REPT-043")
    fun `quiet hours end at the next such time in India, past midnight when they start later than they end`() {
        val night = QuietHours(from = LocalTime.of(22, 0), until = LocalTime.of(7, 0))
        night.endAfter(ist("2026-12-23T22:00")) shouldBe ist("2026-12-24T07:00")
        night.endAfter(ist("2026-12-24T06:59")) shouldBe ist("2026-12-24T07:00")
        night.endAfter(ist("2026-12-24T07:00")).shouldBeNull()
        night.endAfter(ist("2026-12-24T21:59")).shouldBeNull()
        val afternoon = QuietHours(from = LocalTime.of(13, 0), until = LocalTime.of(15, 0))
        afternoon.endAfter(ist("2026-12-23T13:30")) shouldBe ist("2026-12-23T15:00")
        afternoon.endAfter(ist("2026-12-23T15:00")).shouldBeNull()
        shouldThrow<IllegalArgumentException> { QuietHours(LocalTime.NOON, LocalTime.NOON) }
    }

    private fun ist(at: String): Instant = LocalDateTime.parse(at).atZone(ZoneId.of("Asia/Kolkata")).toInstant()

    @Test
    fun `a date of birth is read from its day, month and year, and anything else is no date`() {
        LinkForm(day = "27", month = "03", year = "1985").birthDate shouldBe LocalDate.of(1985, 3, 27)
        LinkForm(day = " 7", month = "3 ", year = "1985").birthDate shouldBe LocalDate.of(1985, 3, 7)
        LinkForm(day = "31", month = "2", year = "1985").birthDate.shouldBeNull()
        LinkForm(day = "27", month = "3", year = "85").birthDate.shouldBeNull()
        LinkForm(day = "27", month = "3").birthDate.shouldBeNull()
        LinkForm(day = "x", month = "3", year = "1985").birthDate.shouldBeNull()
    }

    private fun delivery(): Delivery =
        Delivery(
            id = UUID.randomUUID(),
            reportId = ReportId(UUID.randomUUID()),
            versionId = ReportVersionId(UUID.randomUUID()),
            patientId = PatientId(UUID.randomUUID()),
            channel = MessageChannel.WHATSAPP,
            recipient = SyntheticPeople().people().first().mobile,
            relationship = "self",
            language = "en",
            tokenHash = "0".repeat(64),
            messageId = MessageId(UUID.randomUUID()),
            status = DeliveryStatus.SENT,
            requestedBy = null,
            queuedAt = now,
            sentAt = now,
            failedAt = null,
            expiresAt = now + Duration.ofDays(30),
            failedChecks = 0,
            lockedUntil = null,
            opening = null,
            openedAt = null,
        )
}

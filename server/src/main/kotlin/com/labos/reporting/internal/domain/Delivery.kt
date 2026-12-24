package com.labos.reporting.internal.domain

import com.labos.identity.PatientId
import com.labos.identity.PractitionerId
import com.labos.integration.MessageChannel
import com.labos.integration.MessageId
import com.labos.platform.BusinessRuleViolation
import com.labos.platform.FieldError
import com.labos.platform.InvalidInput
import com.labos.platform.OneTimeCode
import com.labos.platform.StateConflict
import com.labos.platform.UserId
import com.labos.reporting.ReportId
import com.labos.reporting.ReportVersionId
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Duration
import java.time.Instant
import java.time.LocalTime
import java.time.Period
import java.time.ZoneId
import java.util.Base64
import java.util.HexFormat
import java.util.UUID

/**
 * How a lab delivers its signed reports (implementation guide §10.6, ADR-050): whether a report's
 * link goes to the patient on its own once it is signed, for how many days a link opens, whether
 * a report waits for its visit's bill to be paid (ADR-072), and the hours in which a routine one waits
 * for morning (ADR-151).
 */
data class DeliverySettings(
    val automatic: Boolean,
    val linkDays: Int,
    /** Zero for a lab that has never changed them, which has the defaults. */
    val version: Int,
    val holdForDues: Boolean = false,
    val quietHours: QuietHours? = null,
    /** Whether a report's link shows its results on the page, beside the PDF (ADR-158). */
    val resultsOnPage: Boolean = false,
) {
    init {
        require(linkDays in LINK_DAYS) { "A link opens for $LINK_DAYS days" }
    }

    val linkLifetime: Period get() = Period.ofDays(linkDays)

    companion object {
        val LINK_DAYS = 1..90
        val DEFAULT = DeliverySettings(automatic = true, linkDays = 30, version = 0)
    }
}

/** From [from] to [until] each day in India, past midnight when [until] is the earlier. */
data class QuietHours(
    val from: LocalTime,
    val until: LocalTime,
) {
    init {
        require(from != until) { "Quiet hours end at another time than they start" }
    }

    /** When the quiet hours [at] falls in end, or null when it falls in none. */
    fun endAfter(at: Instant): Instant? {
        val local = at.atZone(IST)
        val time = local.toLocalTime()
        val quiet = if (from < until) time >= from && time < until else time >= from || time < until
        if (!quiet) return null
        val day = local.toLocalDate()
        return (if (time < until) day else day.plusDays(1)).atTime(until).atZone(IST).toInstant()
    }

    private companion object {
        val IST: ZoneId = ZoneId.of("Asia/Kolkata")
    }
}

/** Where a delivery's message stands: queued with the provider, sent, or failed for good. */
enum class DeliveryStatus(
    val code: String,
) {
    QUEUED("queued"),
    SENT("sent"),
    FAILED("failed"),
    ;

    companion object {
        fun fromCode(code: String): DeliveryStatus = entries.first { it.code == code }
    }
}

/**
 * A signed version's link, sent once to a number on the patient's record (REQ-REPT-012). The link's
 * token is never kept, only its hash. Five wrong dates of birth or codes in a row lock the link for
 * an hour, and the third lock since it last opened closes it for good (guide §10.6); a check passed
 * gives an [opening] for a few minutes, which the page and the PDF ask for.
 */
data class Delivery(
    val id: UUID,
    val reportId: ReportId,
    val versionId: ReportVersionId,
    val patientId: PatientId,
    val channel: MessageChannel,
    /** The number as the record had it, ten digits. */
    val recipient: String,
    /** Whose number it is, as the record says: self, parent, and so on. */
    val relationship: String,
    val language: String,
    val tokenHash: String,
    val messageId: MessageId,
    val status: DeliveryStatus,
    /** Who sent it; null when it went out on its own once the report was signed. */
    val requestedBy: UserId?,
    val queuedAt: Instant,
    val sentAt: Instant?,
    val failedAt: Instant?,
    val expiresAt: Instant,
    val failedChecks: Int,
    val lockedUntil: Instant?,
    val opening: Opening?,
    val openedAt: Instant?,
    /** The referring doctor it went to, for the doctor's copy (ADR-080); null when it went to the patient's record. */
    val practitionerId: PractitionerId? = null,
    /** How often the link has locked since it last opened. */
    val locks: Int = 0,
    /** When the lab withdrew the link, which opens nothing from then on; null while it stands. */
    val withdrawnAt: Instant? = null,
) {
    val automatic: Boolean get() = requestedBy == null

    /** Whether wrong tries closed the link for good: it stays locked until it expires, and the lab sends the report again. */
    val closed: Boolean get() = locks >= MAX_LOCKS

    /** Whether it is the doctor's copy, which opens with a code sent to the doctor (ADR-080). */
    val toDoctor: Boolean get() = practitionerId != null

    fun opensAt(now: Instant): Boolean = withdrawnAt == null && now.isBefore(expiresAt)

    fun lockedAt(now: Instant): Boolean = lockedUntil?.isAfter(now) == true

    /**
     * What a wrong date of birth or code leaves: the count of failures, and the lock once there are
     * [MAX_FAILED_CHECKS], for an hour or, as the lock that makes [MAX_LOCKS], for as long as the link lives.
     */
    fun failedCheck(now: Instant): CheckFailure {
        val failures = failedChecks + 1
        if (failures < MAX_FAILED_CHECKS) return CheckFailure(failures, null, locks)
        val locked = locks + 1
        return CheckFailure(0, if (locked >= MAX_LOCKS) expiresAt else now + LOCK, locked)
    }

    /** Whether [secret] is the opening a passed check gave, and still lets the patient in at [now]. */
    fun openedBy(
        secret: String,
        now: Instant,
    ): Boolean {
        val current = opening ?: return false
        return now.isBefore(current.expiresAt) &&
            MessageDigest.isEqual(Openings.hash(secret).toByteArray(), current.hash.toByteArray())
    }

    override fun toString(): String = "Delivery($id, ${channel.code}, ${status.code})"

    data class CheckFailure(
        val failedChecks: Int,
        val lockedUntil: Instant?,
        val locks: Int,
    )

    data class Opening(
        val hash: String,
        val expiresAt: Instant,
    )

    companion object {
        /** Wrong dates of birth or codes in a row that lock a link (guide §10.6). */
        const val MAX_FAILED_CHECKS = 5
        val LOCK: Duration = Duration.ofHours(1)

        /** Locks since the link last opened that close it for good: fifteen wrong tries in all. */
        const val MAX_LOCKS = 3
    }
}

/**
 * The secret a passed check gives the patient's browser, in the page's forms only (ADR-050): patient
 * pages set no cookie (ADR-031). 128 random bits as 22 base64url characters; only the hash is kept.
 */
object Openings {
    val LIFETIME: Duration = Duration.ofMinutes(15)
    val FORMAT = Regex("^[A-Za-z0-9_-]{22}$")
    private const val BYTES = 16
    private val random = SecureRandom()

    fun issue(): String = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(BYTES).also(random::nextBytes))

    fun hash(secret: String): String = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(secret.toByteArray()))
}

/** A one-time code sent to open a link, for a patient whose record has no exact date of birth (REQ-REPT-013). */
data class DeliveryCode(
    val id: UUID,
    val deliveryId: UUID,
    val codeHash: String,
    val messageId: MessageId,
    val sentAt: Instant,
    val expiresAt: Instant,
    val failedAttempts: Int,
    val verifiedAt: Instant?,
) {
    fun matches(code: String): Boolean = OneTimeCode.matches(id, code, codeHash)

    /** Whether the code can still open the link at [now]: unused, unexpired, and not tried too often. */
    fun usableAt(now: Instant): Boolean = verifiedAt == null && now.isBefore(expiresAt) && failedAttempts < OneTimeCode.MAX_FAILED_ATTEMPTS

    /** What the patient's [code] amounts to at [now]. */
    fun attempt(
        code: String,
        now: Instant,
    ): CodeOutcome =
        when {
            verifiedAt != null -> CodeOutcome.USED
            !now.isBefore(expiresAt) -> CodeOutcome.EXPIRED
            failedAttempts >= OneTimeCode.MAX_FAILED_ATTEMPTS -> CodeOutcome.LOCKED
            matches(code) -> CodeOutcome.RIGHT
            else -> CodeOutcome.WRONG
        }

    override fun toString(): String = "DeliveryCode($id)"
}

enum class CodeOutcome { RIGHT, WRONG, EXPIRED, LOCKED, USED }

/** How the patient proves the link is theirs (guide §10.6): their date of birth, or a code when the record has only an age. */
enum class LinkCheck(
    val code: String,
) {
    BIRTH_DATE("birth-date"),
    CODE("code"),
}

/** The report isn't signed yet, so there is nothing to send. */
class ReportNotAuthorised :
    StateConflict("REPORTING_REPORT_NOT_AUTHORISED", "Only a signed report can be sent to the patient")

/** A report prints only on a report printer at its own site (ADR-082). */
class PrinterElsewhere : BusinessRuleViolation("REPORTING_PRINTER_ELSEWHERE", "The printer isn't at the report's site")

/** The signed report is being amended: its new version goes out once signed (ADR-073). */
class ReportBeingAmended :
    StateConflict("REPORTING_REPORT_BEING_AMENDED", "The report is being amended: its new version can be sent once signed")

/** The patient hasn't agreed to reports by the channel chosen (plan §11). */
class NoChannelConsent :
    BusinessRuleViolation(
        "REPORTING_NO_CHANNEL_CONSENT",
        "The patient hasn't agreed to receive reports this way; ask for their consent first",
    )

/** The number chosen isn't on the patient's record any more. */
class DeliveryMobileNotOnRecord :
    BusinessRuleViolation("REPORTING_MOBILE_NOT_ON_RECORD", "That number is no longer on the patient's record; choose again")

/** The patient's record has no email address for a report by email (ADR-081): the desk gives it first. */
class NoEmailOnRecord :
    BusinessRuleViolation("REPORTING_NO_EMAIL_ON_RECORD", "The patient's record has no email address; add it first")

/** A sensitive report's release is the patient's own: it never goes to the doctor's copy (ADR-080). */
class SensitiveReportToDoctor :
    BusinessRuleViolation("REPORTING_SENSITIVE_TO_DOCTOR", "A report with a sensitive test isn't sent to the doctor; the patient shares it")

/** The visit names no referring doctor to send the doctor's copy to (ADR-080). */
class NoReferringDoctor :
    StateConflict("REPORTING_NO_REFERRING_DOCTOR", "The visit names no referring doctor")

/** The lab has no mobile number for the referring doctor (ADR-080). */
class ReferringDoctorHasNoMobile :
    BusinessRuleViolation("REPORTING_DOCTOR_HAS_NO_MOBILE", "The lab has no mobile number for the referring doctor; add it first")

/** A delivery asked for what can't be sent: an unknown channel or language. */
class InvalidDelivery(
    errors: List<FieldError>,
) : InvalidInput("REPORTING_DELIVERY_INVALID", "The delivery isn't valid", errors)

/** The delivery settings asked for can't be kept. */
class InvalidDeliverySettings(
    errors: List<FieldError>,
) : InvalidInput("REPORTING_DELIVERY_SETTINGS_INVALID", "The delivery settings aren't valid", errors)

/** The lab holds reports for dues, and the visit isn't paid for: its bill is due, cancelled, or not made yet (ADR-072). */
class ReportHeldForDues :
    BusinessRuleViolation("REPORTING_REPORT_HELD_FOR_DUES", "The report is held until the visit is billed and its bill is paid")

/** The link is locked for an hour after five wrong dates of birth or codes in a row (guide §10.6). */
class ReportLinkLocked :
    BusinessRuleViolation("REPORTING_LINK_LOCKED", "Too many wrong tries: the link is locked for an hour")

/** The date of birth entered isn't the patient's. */
class WrongBirthDate :
    InvalidInput("REPORTING_LINK_BIRTH_DATE_WRONG", "The date of birth doesn't match", listOf(FieldError("birth-date", "Wrong")))

/** The code entered isn't the one sent. */
class WrongLinkCode :
    InvalidInput("REPORTING_LINK_CODE_WRONG", "The code is wrong", listOf(FieldError("code", "Wrong")))

/** The code can't open the link any more: expired, tried too often or used; a new one is needed. */
class LinkCodeSpent :
    BusinessRuleViolation("REPORTING_LINK_CODE_SPENT", "The code can no longer be used; send a new code")

/** Too many codes were sent for the link in the last hour. */
class TooManyLinkCodes :
    BusinessRuleViolation("REPORTING_LINK_TOO_MANY_CODES", "Too many codes were sent for this link; try again later")

/** The lab is correcting the report, so its link gives no version until the corrected one is signed (ADR-073). */
class ReportLinkBeingCorrected :
    StateConflict("REPORTING_LINK_BEING_CORRECTED", "The lab is correcting this report: it opens again once the corrected report is signed")

/** The link's check passed too long ago, or never: the patient checks again. */
class ReportLinkNotOpened :
    BusinessRuleViolation("REPORTING_LINK_NOT_OPENED", "Enter your date of birth or a code again to open the report")

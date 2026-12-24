package com.labos.reporting.internal.domain

import com.labos.catalog.TestVersionDetails
import com.labos.catalog.Tube
import com.labos.orders.VisitId
import com.labos.orders.VisitSummary
import com.labos.platform.FieldError
import com.labos.platform.InvalidInput
import com.labos.platform.LabDetails
import com.labos.platform.RegistrationDocument
import com.labos.platform.RulePack
import com.labos.platform.SiteDetails
import com.labos.platform.SiteId
import com.labos.platform.StateConflict
import com.labos.platform.UserId
import com.labos.quality.ReportAccreditation
import com.labos.reporting.ReportId
import com.labos.results.EarlierResult
import com.labos.results.VisitTestResult
import java.time.Instant

/** How far a visit's report is (ADR-046, ADR-048). Release and delivery follow in later iterations. */
enum class ReportStatus(
    val code: String,
) {
    /** Some of the visit's tests aren't validated yet. */
    DRAFT("draft"),

    /** Every test is validated: it waits for a signatory. */
    READY("ready"),

    /** A signatory has signed it: its signed version is the report, until an amendment (ADR-073). */
    AUTHORISED("authorised"),

    /** Every test was cancelled before one was signed (ADR-100): it waits for no one, unless a test is added. */
    CANCELLED("cancelled"),
    ;

    companion object {
        fun fromCode(code: String): ReportStatus = entries.first { it.code == code }
    }
}

/** A visit's report, and how far its tests are. */
data class Report(
    val id: ReportId,
    val visitId: VisitId,
    val siteId: SiteId,
    val status: ReportStatus,
    /** The visit's tests, those validated, and the validated values outside their ranges. */
    val progress: ReportProgress,
    val readyAt: Instant?,
    val authorisedAt: Instant?,
    val createdAt: Instant,
    val updatedAt: Instant,
    val version: Int,
    /** The amendment under way, while a signatory has reopened the signed report (ADR-073). */
    val amendment: Amendment? = null,
    /** The interim version signed last, while the report's other tests are still to come (ADR-076). */
    val interimVersion: Int? = null,
    /** What a signatory wrote on it for this patient, which its next version prints (ADR-157). */
    val comment: SignatoryComment? = null,
) {
    init {
        require(interimVersion == null || (status != ReportStatus.AUTHORISED && amendment == null)) {
            "Only a report still to be signed in full follows an interim"
        }
    }

    /** Whether it has a signed version in force: it is authorised, or follows an interim version (ADR-076). */
    val signed: Boolean get() = status == ReportStatus.AUTHORISED || interimVersion != null

    /**
     * Whether its validated tests may go back to the bench without an amendment (ADR-101): nothing
     * signed is in force, or the amendment is already under way.
     */
    val testsReturnable: Boolean get() = !signed || amendment != null

    /** Whether a signatory may comment on it: a version of it is still to be signed (ADR-157). */
    val commentable: Boolean get() = status == ReportStatus.DRAFT || status == ReportStatus.READY

    /**
     * Whether a signatory may sign it now as an interim: a draft with a test validated, also while it is
     * being amended (ADR-076, ADR-141).
     */
    val interimSignable: Boolean get() = status == ReportStatus.DRAFT && progress.validated > 0
}

/** What a signatory [by] wrote on one patient's report at [at], about the results validated by then (ADR-157). */
data class SignatoryComment(
    val text: String,
    val at: Instant,
    val by: UserId,
) {
    init {
        require(text.isNotBlank() && text.length <= MAX_LENGTH) { "A comment says something, briefly" }
    }

    override fun toString(): String = "SignatoryComment(at=$at)"

    companion object {
        const val MAX_LENGTH = 1_000
    }
}

/**
 * A signed report reopened to be corrected (ADR-073): it follows its results again, and the version
 * a signatory signs next replaces version [replaces], carrying [reason].
 */
data class Amendment(
    val replaces: Int,
    val reason: String,
    val startedAt: Instant,
    val startedBy: UserId,
) {
    init {
        require(replaces > 0 && reason.isNotBlank() && reason.length <= MAX_REASON) { "An amendment replaces a version, for a reason" }
    }

    override fun toString(): String = "Amendment(replaces=$replaces)"

    companion object {
        const val MAX_REASON = 500
    }
}

/**
 * How many of a visit's tests are validated, and how many of their values are flagged: outside
 * their ranges, or compared with no range, so that nothing says they are normal (ADR-104).
 */
data class ReportProgress(
    val tests: Int,
    val validated: Int,
    val flagged: Int,
) {
    init {
        require(tests > 0 && validated in 0..tests && flagged >= 0) { "A report's progress counts its visit's tests" }
    }

    val status: ReportStatus get() = if (validated == tests) ReportStatus.READY else ReportStatus.DRAFT

    companion object {
        /** The progress of [visit]'s report, from its test [results]. */
        fun of(
            visit: VisitSummary,
            results: Collection<VisitTestResult>,
        ): ReportProgress {
            val items = visit.items.map { it.id }.toSet()
            val validated = results.filter { it.validated && it.orderItemId in items }
            return ReportProgress(
                tests = items.size,
                validated = validated.size,
                flagged = validated.sumOf { result -> result.values.count { it.flag?.marked == true || it.flag?.unchecked == true } },
            )
        }
    }
}

/** A detail the lab must give before its reports can be signed: none of them is a patient's. */
enum class MissingDetail(
    val code: String,
) {
    /** The site has no postal address. */
    SITE_ADDRESS("site_address"),

    /** The site's rule-pack requires a registration number on reports, and the site has none. */
    REGISTRATION_NUMBER("registration_number"),
}

/**
 * Everything a report shows, read together (ADR-046): the lab and the site with the rule-pack it
 * follows, the visit and its patient as the visit recorded them, and each test in the visit's order
 * with the version ordered, its tube, and its result once there is one.
 */
data class ReportContent(
    val report: Report,
    val lab: LabDetails,
    val site: SiteDetails,
    val rules: RulePack,
    val visit: VisitSummary,
    val tests: List<ReportTest>,
    /** The lab's report settings it was gathered with (ADR-075). */
    val settings: ReportSettings = ReportSettings.DEFAULT,
    /** What the site's NABL accreditation lets the report claim on the day it was gathered (ADR-084). */
    val accreditation: ReportAccreditation? = null,
    /** The version signed last, which the next one follows; null before the first. */
    val previous: PreviousVersion? = null,
) {
    /** The number the version signed next has: a voided version keeps its own (ADR-141). */
    val nextVersion: Int get() = (previous?.number ?: 0) + 1

    /**
     * Why the next version amends one a reader may hold: the amendment under way, or the one its
     * interim was signed for, which the version completing it is still part of (ADR-141).
     */
    val amendment: ReportModel.Amendment?
        get() =
            report.amendment?.let { ReportModel.Amendment(it.replaces, it.reason) }
                ?: previous?.takeIf { report.interimVersion == it.number }?.let { interim ->
                    interim.amendmentReason?.let { ReportModel.Amendment(interim.number, it) }
                }

    /** The number of the version before the next one, when that was voided (ADR-141). */
    val replacesVoided: Int? get() = previous?.takeIf { it.status == ReportVersionStatus.VOIDED }?.number

    /** Whether a test was validated after the signatory's comment was written, so the comment may not fit it (ADR-157). */
    val commentOutdated: Boolean
        get() = report.comment?.let { comment -> tests.any { it.validated && it.result?.validatedAt?.isAfter(comment.at) == true } } == true

    /** What the lab has yet to give before the report can be signed. */
    val missing: List<MissingDetail>
        get() =
            listOfNotNull(
                MissingDetail.SITE_ADDRESS.takeIf { site.address == null },
                MissingDetail.REGISTRATION_NUMBER.takeIf {
                    rules.showsRegistrationOn(RegistrationDocument.REPORT) && site.registrationNumber == null
                },
            )

    override fun toString(): String = "ReportContent(${report.id})"
}

/** The version of a report signed last, as the next one follows it. */
data class PreviousVersion(
    val number: Int,
    val status: ReportVersionStatus,
    val amendmentReason: String?,
) {
    override fun toString(): String = "PreviousVersion(number=$number, status=$status)"
}

/** One of a visit's tests on its report. */
data class ReportTest(
    val item: VisitSummary.Item,
    val version: TestVersionDetails,
    val tube: Tube,
    /** Its result, or null before its sample was accepted. */
    val result: VisitTestResult?,
    /** The patient's earlier results of the test, Lab OS's and migrated, the latest first, when the lab shows them (ADR-075, ADR-093). */
    val earlier: List<EarlierResult> = emptyList(),
) {
    /** Whether it goes on the report: validated. Any other test is still pending. */
    val validated: Boolean get() = result?.validated == true
}

/** Only a draft with a validated test is signed as an interim report (ADR-076). */
class InterimNotAllowed :
    StateConflict("REPORTING_INTERIM_NOT_ALLOWED", "Only a draft report with a validated test is signed as an interim")

/** The lab has given no pre-printed letterhead to print on (ADR-077). */
class LetterheadNotSet :
    StateConflict("REPORTING_LETTERHEAD_NOT_SET", "The lab has given no pre-printed letterhead to print on")

/** The version was signed before Lab OS kept what each version printed, so it has no copy for letterhead (ADR-077). */
class ReportCopyUnavailable :
    StateConflict("REPORTING_COPY_UNAVAILABLE", "The version was signed before what copies are printed from was kept")

/** Only a signed report, not already being amended, can be amended (ADR-073). */
class ReportNotAmendable :
    StateConflict("REPORTING_REPORT_NOT_AMENDABLE", "Only a signed report, not already being amended, can be amended")

/** Only an amendment under way is called off (ADR-141). */
class ReportNotBeingAmended : StateConflict("REPORTING_REPORT_NOT_BEING_AMENDED", "The report isn't being amended")

/** The report no longer prints what its signed version does, so the amendment goes on to its next version (ADR-141). */
class AmendmentChanged :
    StateConflict("REPORTING_AMENDMENT_CHANGED", "A test is still at the bench, or a result has changed since the report was signed")

/** Only a report with a signed version in force is voided (ADR-141). */
class ReportNotVoidable : StateConflict("REPORTING_REPORT_NOT_VOIDABLE", "Only a signed report can be voided")

/** Voiding a report: the reason is missing or too long. */
class InvalidVoid(
    errors: List<FieldError>,
) : InvalidInput("REPORTING_VOID_INVALID", "The report can't be voided as asked", errors)

/** A visit whose report is signed in one patient's name moves to another only once that report is voided (ADR-141). */
class VisitReportSigned :
    StateConflict("REPORTING_VISIT_REPORT_SIGNED", "The visit's report is signed: void it before moving the visit to another patient")

/** A signed report's tests go back to the bench only by amending it (ADR-101). */
class ReportSigned :
    StateConflict("REPORTING_REPORT_SIGNED", "The report has a signed version: amend it to send a test back to the bench")

/** Only a report that still waits for a signature takes a signatory's comment (ADR-157). */
class ReportNotCommentable :
    StateConflict("REPORTING_REPORT_NOT_COMMENTABLE", "Only a report waiting to be signed takes a comment: amend a signed one first")

/** A signatory's comment is empty or too long. */
class InvalidComment(
    errors: List<FieldError>,
) : InvalidInput("REPORTING_COMMENT_INVALID", "Write a comment of up to ${SignatoryComment.MAX_LENGTH} characters", errors)

/** Sending tests back to the bench: the reason is missing or too long, or a test named isn't one of the report's validated tests. */
class InvalidTestReturn(
    errors: List<FieldError>,
) : InvalidInput("REPORTING_TEST_RETURN_INVALID", "The tests can't be sent back as asked", errors)

/** The amendment's reason is missing or too long, or a test named isn't one of the report's validated tests. */
class InvalidAmendment(
    errors: List<FieldError>,
) : InvalidInput("REPORTING_AMENDMENT_INVALID", "The amendment isn't valid", errors)

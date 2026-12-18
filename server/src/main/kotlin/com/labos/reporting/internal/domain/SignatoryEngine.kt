package com.labos.reporting.internal.domain

import com.labos.platform.Department
import com.labos.platform.StaffProfile
import java.time.LocalDate

/** Something that stops a signatory signing a report now (plan §11, ADR-047). */
enum class SigningBlockReason(
    val code: String,
) {
    /** Some of the visit's tests aren't validated yet. */
    REPORT_NOT_READY("report_not_ready"),

    /** The site lacks a detail its reports must print: its address, or its registration number. */
    SITE_DETAILS_MISSING("site_details_missing"),

    /** The staff registry records no postgraduate qualification for the signatory. */
    NO_QUALIFICATION("no_qualification"),

    /** The staff registry records no council registration for the signatory. */
    NO_COUNCIL_REGISTRATION("no_council_registration"),

    /** The signatory's council registration was valid only until a day that has passed. */
    COUNCIL_REGISTRATION_EXPIRED("council_registration_expired"),

    /** The site's rule-pack says nothing of who signs which reports, so no one may. */
    NO_SIGNATORY_RULES("no_signatory_rules"),

    /** A test's version names no department, so no one can tell who may sign it. */
    DEPARTMENT_NOT_SET("department_not_set"),

    /** A test's department is outside the subjects of the signatory's qualifications. */
    OUTSIDE_SUBJECT("outside_subject"),
}

/** One block, with the test and department it concerns when it concerns one. */
data class SigningBlock(
    val reason: SigningBlockReason,
    val testCode: String? = null,
    val department: Department? = null,
)

/** Whether a signatory may sign a report now, and if not, every block in the way. */
data class SigningEligibility(
    val blocks: List<SigningBlock>,
) {
    val eligible: Boolean get() = blocks.isEmpty()
}

/**
 * The signatory engine (plan §4.3, §11; guide §10.4; ADR-047): may this signatory sign this report
 * today? The report must be complete and its site's details given; the signatory's council
 * registration recorded and valid today in India; and every test's department within the subjects
 * of their qualifications, by the site's rule-pack. It is deterministic: the same report, profile and
 * day always give the same answer. The presence rule joins it with signing, which records the evidence.
 * Asked of an [interim][check] report (ADR-076), it needs a draft with a validated test instead of a
 * ready one; the signatory must still cover every test's department, those to come included.
 */
object SignatoryEngine {
    fun check(
        content: ReportContent,
        profile: StaffProfile?,
        today: LocalDate,
        interim: Boolean = false,
    ): SigningEligibility {
        val blocks = mutableListOf<SigningBlock>()
        val signable = if (interim) content.report.interimSignable else content.report.status == ReportStatus.READY
        if (!signable) blocks += SigningBlock(SigningBlockReason.REPORT_NOT_READY)
        if (content.missing.isNotEmpty()) blocks += SigningBlock(SigningBlockReason.SITE_DETAILS_MISSING)
        val registration = profile?.councilRegistration
        when {
            registration == null -> blocks += SigningBlock(SigningBlockReason.NO_COUNCIL_REGISTRATION)
            !registration.validOn(today) -> blocks += SigningBlock(SigningBlockReason.COUNCIL_REGISTRATION_EXPIRED)
        }
        val qualifications = profile?.qualifications.orEmpty()
        if (qualifications.isEmpty()) blocks += SigningBlock(SigningBlockReason.NO_QUALIFICATION)
        val rules = content.rules.signatories
        if (rules == null) blocks += SigningBlock(SigningBlockReason.NO_SIGNATORY_RULES)
        // Departments outside the subjects are named only when there are subjects and rules to judge them by.
        val covered = if (rules != null && qualifications.isNotEmpty()) rules.departmentsFor(qualifications) else null
        content.tests.forEach { test ->
            val code = test.item.testCode
            val department = test.version.department
            if (department == null) {
                blocks += SigningBlock(SigningBlockReason.DEPARTMENT_NOT_SET, code)
            } else if (covered != null && department !in covered) {
                blocks += SigningBlock(SigningBlockReason.OUTSIDE_SUBJECT, code, department)
            }
        }
        return SigningEligibility(blocks)
    }
}

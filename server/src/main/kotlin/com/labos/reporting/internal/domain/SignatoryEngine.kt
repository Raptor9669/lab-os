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

    /** A test was validated against a sex or age the lab has since corrected (ADR-103). */
    PATIENT_CORRECTED("patient_corrected"),

    /** A test was validated against a reference range the lab has since corrected (ADR-145). */
    RANGES_CORRECTED("ranges_corrected"),

    /** A test was validated after the signatory's comment was written (ADR-157). */
    COMMENT_OUTDATED("comment_outdated"),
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
    /**
     * The departments a colleague must co-sign for (ADR-106): those outside the signatory's subjects,
     * when they cover the rest of the report and nothing else is in the way. Empty otherwise.
     */
    val coSignatureFor: Set<Department> = emptySet(),
) {
    val eligible: Boolean get() = blocks.isEmpty()
}

/**
 * The signatory engine (plan §4.3, §11; guide §10.4; ADR-047): may this signatory sign this report
 * today? The report must be complete and its site's details given; the signatory's council
 * registration recorded and valid today in India; and every test's department within the subjects
 * of their qualifications, by the site's rule-pack; and nothing on it is [outdated]. It is deterministic: the same report, profile and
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
        blocks += outdated(content)
        return SigningEligibility(blocks, coSignatureFor(content, blocks, covered))
    }

    /** What was validated or written before a change [content] must be read again for; whoever signs, it blocks them all. */
    fun outdated(content: ReportContent): List<SigningBlock> =
        buildList {
            content.tests.filter { it.result?.patientCorrected == true }.forEach {
                add(SigningBlock(SigningBlockReason.PATIENT_CORRECTED, it.item.testCode))
            }
            content.tests.filter { it.result?.rangesCorrected == true }.forEach {
                add(SigningBlock(SigningBlockReason.RANGES_CORRECTED, it.item.testCode))
            }
            if (content.commentOutdated) add(SigningBlock(SigningBlockReason.COMMENT_OUTDATED))
        }

    /** The departments [blocks] leave to a co-signatory: every block is one, and the signatory covers a test themselves. */
    private fun coSignatureFor(
        content: ReportContent,
        blocks: List<SigningBlock>,
        covered: Set<Department>?,
    ): Set<Department> {
        val outside = blocks.filter { it.reason == SigningBlockReason.OUTSIDE_SUBJECT }
        val leads = covered != null && content.tests.any { it.version.department in covered }
        return if (outside.isEmpty() || outside.size < blocks.size ||
            !leads
        ) {
            emptySet()
        } else {
            outside.mapNotNullTo(LinkedHashSet()) { it.department }
        }
    }

    /**
     * Who signs [content] when [profile] starts it and names [colleagues] to co-sign (ADR-106), or
     * null when it can't be signed so. [profile] signs every department within their subjects. Each
     * colleague, in the order named, signs those still left that are within theirs, if their council
     * registration is valid [today]; one left with none isn't needed, and signs nothing. Every
     * department must find a signatory.
     */
    fun plan(
        content: ReportContent,
        profile: StaffProfile,
        colleagues: List<StaffProfile>,
        today: LocalDate,
        interim: Boolean = false,
    ): SigningPlan? {
        val eligibility = check(content, profile, today, interim)
        val rules = content.rules.signatories
        val departments = content.tests.mapNotNullTo(LinkedHashSet()) { it.version.department }
        if (eligibility.eligible) return SigningPlan(profile, departments, emptyList())
        if (eligibility.coSignatureFor.isEmpty() || rules == null) return null
        val left = eligibility.coSignatureFor.toMutableSet()
        val coSignatories =
            colleagues
                .filter { it.userId != profile.userId && it.councilRegistration?.validOn(today) == true }
                .distinctBy { it.userId }
                .mapNotNull { colleague ->
                    val theirs = left.intersect(rules.departmentsFor(colleague.qualifications))
                    left -= theirs
                    (colleague to theirs).takeIf { theirs.isNotEmpty() }
                }
        return SigningPlan(profile, departments - eligibility.coSignatureFor, coSignatories).takeIf { left.isEmpty() }
    }

    /**
     * Whether [profile] may still co-sign [content] for [departments] [today] (ADR-106): their council
     * registration is valid, the departments are still within their subjects by the site's rule-pack,
     * and the site's details are given.
     */
    fun mayCoSign(
        content: ReportContent,
        profile: StaffProfile?,
        departments: Set<Department>,
        today: LocalDate,
    ): Boolean {
        val rules = content.rules.signatories
        return profile != null &&
            rules != null &&
            content.missing.isEmpty() &&
            profile.councilRegistration?.validOn(today) == true &&
            rules.departmentsFor(profile.qualifications).containsAll(departments)
    }
}

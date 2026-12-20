package com.labos.reporting.internal.domain

import com.labos.platform.Department
import com.labos.platform.StaffProfile
import com.labos.platform.UserId
import com.labos.reporting.ReportId
import com.labos.reporting.ReportVersionId
import java.time.Instant
import java.util.UUID

/** The departments of a report one of its signatories signs for (ADR-106), as the report prints them beside their name. */
data class SigningShare(
    val signatory: UserId,
    /** The name the signatory's council registers them under. */
    val name: String,
    val departments: Set<Department>,
) {
    init {
        require(departments.isNotEmpty()) { "A signatory signs for a department" }
    }
}

/**
 * Who signs a report whose tests span more than one signatory's subjects (ADR-106): the signatory
 * who starts it, then each colleague they named who is needed, with the departments each signs for.
 * Between them they cover every test's department, and no department is signed for twice.
 */
data class SigningPlan(
    val lead: StaffProfile,
    val leadDepartments: Set<Department>,
    val coSignatories: List<Pair<StaffProfile, Set<Department>>>,
) {
    /** Whether the report needs anyone but the signatory who starts it. */
    val coSigned: Boolean get() = coSignatories.isNotEmpty()

    /** Every signatory's share, the first signatory's first. */
    val shares: List<SigningShare>
        get() =
            (listOf(lead to leadDepartments) + coSignatories).map { (profile, departments) ->
                SigningShare(profile.userId, profile.registeredName, departments)
            }
}

enum class CoSigningStatus(
    val code: String,
) {
    /** Some of its signatories are still to sign. */
    OPEN("open"),

    /** Every signatory signed: its version is the report. */
    COMPLETED("completed"),

    /** The report moved on, or a signatory cancelled it: what was signed is discarded, and the report is signed afresh. */
    CANCELLED("cancelled"),
    ;

    companion object {
        fun fromCode(code: String): CoSigningStatus = entries.first { it.code == code }
    }
}

/** One signatory's part in a co-signing: their share, and how they signed, once they have. */
data class CoSignature(
    val position: Int,
    val share: SigningShare,
    val certificateId: UUID? = null,
    val signedAt: Instant? = null,
    val evidence: SigningEvidence? = null,
) {
    val signed: Boolean get() = signedAt != null
}

/**
 * A report being signed by more than one signatory (ADR-106): its one PDF, carrying the signatures
 * given so far, waits for the rest. It stands only while the report's row version is
 * [reportVersion]: once the report moves on, what was signed no longer says what the report says.
 */
data class CoSigning(
    val id: UUID,
    val reportId: ReportId,
    /** The version the last signature makes, as the PDF's QR code names it. */
    val versionId: ReportVersionId,
    val reportVersion: Int,
    val contentHash: ByteArray,
    /** The PDF as signed so far; cleared once the co-signing closes. */
    val document: ByteArray?,
    /** The render model the PDF was made from, as JSON, which its version keeps (ADR-077); cleared with it. */
    val model: String?,
    val status: CoSigningStatus,
    val signatures: List<CoSignature>,
    val startedAt: Instant,
) {
    /** Those still to sign. */
    val waiting: List<CoSignature> get() = signatures.filterNot { it.signed }

    /** Whether it still stands for [report]: it is open, and the report hasn't moved since the latest signature. */
    fun standsFor(report: Report): Boolean = status == CoSigningStatus.OPEN && report.id == reportId && report.version == reportVersion

    /** [signatory]'s part, if they are still to sign. */
    fun waitingFor(signatory: UserId): CoSignature? = waiting.firstOrNull { it.share.signatory == signatory }

    override fun toString(): String = "CoSigning($id, ${signatures.count { it.signed }} of ${signatures.size} signed)"

    companion object {
        /** A co-signing may name this many signatories: one for each subject a signatory may hold. */
        const val MAX_CO_SIGNATORIES = 2
        const val MAX_REASON = 500
    }
}

package com.labos.catalog.internal.domain

import com.labos.catalog.Formula
import com.labos.catalog.RangeSex
import com.labos.catalog.Tube
import com.labos.platform.Department
import com.labos.platform.FieldError
import java.math.BigDecimal
import java.time.Instant
import java.util.Locale
import java.util.UUID

/**
 * A test the lab offers, by the lab's own code, which never changes (ADR-037). Its [version] is the
 * optimistic lock for the test and all its versions: every change moves it on.
 */
internal data class LabTest(
    val id: UUID,
    val code: String,
    val version: Int,
    val createdAt: Instant,
) {
    companion object {
        const val MAX_CODE = 16
        private val CODE = Regex("^[A-Z0-9][A-Z0-9-]{0,15}$")

        /** [entered] as a test code: trimmed and in capitals. */
        fun code(entered: String): String {
            val code = entered.trim().uppercase(Locale.ROOT)
            if (!CODE.matches(code)) throw InvalidTest(listOf(FieldError("code", "Format")))
            return code
        }
    }
}

/** A reference range of a parameter: for a sex and an age band in days, with its limits and their source. */
internal data class ReferenceRange(
    val sex: RangeSex,
    val ageFromDays: Int,
    /** The day of age the range no longer applies from; null for no end. */
    val ageToDays: Int?,
    val low: BigDecimal?,
    val high: BigDecimal?,
    val source: String,
    /** Below it a value is critical-low, and above [criticalHigh] critical-high (ADR-068); null for none. */
    val criticalLow: BigDecimal? = null,
    val criticalHigh: BigDecimal? = null,
) {
    /** Whether one patient could fall under both ranges. */
    fun overlaps(other: ReferenceRange): Boolean =
        sex.meets(other.sex) && ageFromDays < (other.ageToDays ?: Int.MAX_VALUE) && other.ageFromDays < (ageToDays ?: Int.MAX_VALUE)
}

/**
 * One analyte of a test: a base test, the decimals it is reported to when it has a unit, and its
 * ranges. One without a unit is entered as text, from its [answers], or as a [narrative] (ADR-067).
 */
internal data class TestParameter(
    val code: String,
    val name: String,
    val baseTest: String,
    val decimals: Int?,
    val ranges: List<ReferenceRange>,
    val answers: List<Answer> = emptyList(),
    val narrative: Boolean = false,
    /** How much a value may change from the patient's last before it is looked at (ADR-070). */
    val delta: DeltaRule? = null,
    /** How the value is worked out from other parameters of the version (ADR-071). */
    val calculation: CalculationRule? = null,
)

/** A calculated parameter's formula on other parameters of its version, and its source. */
internal data class CalculationRule(
    val formula: Formula,
    val source: String,
)

/** A parameter's delta rule: the largest change in its unit, as a percent of the last value, or both, within some days. */
internal data class DeltaRule(
    val maxChange: BigDecimal?,
    val maxPercent: Int?,
    val withinDays: Int,
    val source: String,
)

/** One answer of a parameter's answer list, in the order the bench reads them, and whether it is abnormal. */
internal data class Answer(
    val label: String,
    val abnormal: Boolean,
)

/** Everything a version of a test says, checked (REQ-CATL-004, REQ-CATL-005, REQ-CATL-006). */
internal data class TestContent(
    val name: String,
    /** The department, which decides who signs its reports (ADR-047); null only in a version saved before tests named one. */
    val department: Department?,
    val method: String?,
    val tube: Tube,
    val routineHours: Int,
    val urgentHours: Int?,
    val preparation: String?,
    val parameters: List<TestParameter>,
    /**
     * A sensitive test, such as HIV, a genetic test or one PCPNDT flags: its report is never sent by
     * WhatsApp or SMS on its own (plan §3.5, ADR-050). The pathologist approves it with the version.
     */
    val sensitive: Boolean = false,
)

/** The status of a version: open as a [DRAFT] or [REJECTED] draft, or [APPROVED], when it never changes. */
internal enum class TestVersionStatus(
    val code: String,
) {
    DRAFT("draft"),
    REJECTED("rejected"),
    APPROVED("approved"),
    ;

    companion object {
        fun fromCode(code: String): TestVersionStatus = entries.first { it.code == code }
    }
}

/** A numbered version of a test. Once approved, it never changes. */
internal data class TestVersion(
    val id: UUID,
    val testId: UUID,
    val number: Int,
    val status: TestVersionStatus,
    val content: TestContent,
    val updatedAt: Instant,
    val updatedBy: UUID?,
    val reviewedAt: Instant? = null,
    val reviewedBy: UUID? = null,
    val reviewNote: String? = null,
) {
    val open: Boolean get() = status != TestVersionStatus.APPROVED

    /** The draft saved with [content]: a draft again, for the pathologist to review. */
    fun saved(
        content: TestContent,
        at: Instant,
        by: UUID?,
    ): TestVersion {
        check(open) { "An approved version never changes" }
        return copy(
            status = TestVersionStatus.DRAFT,
            content = content,
            updatedAt = at,
            updatedBy = by,
            reviewedAt = null,
            reviewedBy = null,
            reviewNote = null,
        )
    }

    /** Approved by the pathologist [by]: active from [at], and never changed again. */
    fun approved(
        by: UUID,
        at: Instant,
        note: String?,
    ): TestVersion {
        if (status == TestVersionStatus.REJECTED) throw TestDraftRejected()
        check(status == TestVersionStatus.DRAFT) { "Only a draft is approved" }
        if (content.department == null) throw TestNeedsDepartment()
        return copy(status = TestVersionStatus.APPROVED, reviewedAt = at, reviewedBy = by, reviewNote = note)
    }

    /** Rejected by the pathologist [by], for [reason]; it stays open to change. */
    fun rejected(
        by: UUID,
        at: Instant,
        reason: String,
    ): TestVersion {
        if (reason.isBlank()) throw RejectionNeedsReason()
        if (status == TestVersionStatus.REJECTED) throw TestDraftRejected()
        check(status == TestVersionStatus.DRAFT) { "Only a draft is rejected" }
        return copy(status = TestVersionStatus.REJECTED, reviewedAt = at, reviewedBy = by, reviewNote = reason)
    }
}

/** A version's number, status and, once approved, when it became active. */
internal data class TestVersionSummary(
    val number: Int,
    val status: TestVersionStatus,
    val approvedAt: Instant?,
)

/** A test as staff see it: its active version, its open draft, and every version, newest first. */
internal data class TestRecord(
    val test: LabTest,
    val active: TestVersion?,
    val draft: TestVersion?,
    val versions: List<TestVersionSummary>,
)

/** A test in the lab's list: its name, from the active version or else the draft. */
internal data class TestListing(
    val id: UUID,
    val code: String,
    val name: String,
    val activeVersion: Int?,
    val draftStatus: TestVersionStatus?,
)

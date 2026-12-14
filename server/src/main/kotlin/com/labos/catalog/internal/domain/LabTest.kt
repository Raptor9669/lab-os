package com.labos.catalog.internal.domain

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

/** What a specimen is collected in. */
internal enum class Tube(
    val code: String,
) {
    EDTA("edta"),
    SERUM("serum"),
    FLUORIDE("fluoride"),
    CITRATE("citrate"),
    HEPARIN("heparin"),
    URINE("urine"),
    STOOL("stool"),
    OTHER("other"),
    ;

    companion object {
        fun fromCode(code: String): Tube? = entries.firstOrNull { it.code == code }
    }
}

/** Whom a reference range applies to. A patient whose sex is recorded as other gets [ANY] only. */
internal enum class RangeSex(
    val code: String,
) {
    ANY("any"),
    FEMALE("female"),
    MALE("male"),
    ;

    /** Whether one patient could fall under both: [ANY] meets either sex. */
    fun meets(other: RangeSex): Boolean = this == ANY || other == ANY || this == other

    companion object {
        fun fromCode(code: String): RangeSex? = entries.firstOrNull { it.code == code }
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
) {
    /** Whether one patient could fall under both ranges. */
    fun overlaps(other: ReferenceRange): Boolean =
        sex.meets(other.sex) && ageFromDays < (other.ageToDays ?: Int.MAX_VALUE) && other.ageFromDays < (ageToDays ?: Int.MAX_VALUE)
}

/** One analyte of a test: a base test, the decimals it is reported to when it has a unit, and its ranges. */
internal data class TestParameter(
    val code: String,
    val name: String,
    val baseTest: String,
    val decimals: Int?,
    val ranges: List<ReferenceRange>,
)

/** Everything a version of a test says, checked (REQ-CATL-004, REQ-CATL-005). */
internal data class TestContent(
    val name: String,
    val method: String?,
    val tube: Tube,
    val routineHours: Int,
    val urgentHours: Int?,
    val preparation: String?,
    val parameters: List<TestParameter>,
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

package com.labos.platform

import java.util.UUID

/**
 * Emergency ("break-glass") access (ADR-116, guide §8.4): a restricted record a staff member opened
 * with a written reason, for a short time. The module that restricts a record asks here before it
 * refuses to show it.
 */
interface EmergencyAccess {
    /** The current user's open access to the [kind] of record [record], for the audit event of the view; null when there is none. */
    fun openTo(
        kind: RestrictedKind,
        record: UUID,
    ): UUID?
}

/** The kinds of record whose values only some staff see (ADR-079). */
enum class RestrictedKind(
    val code: String,
) {
    REPORT("report"),
    TEST_RESULT("test-result"),
    ;

    companion object {
        fun fromCode(code: String): RestrictedKind? = entries.firstOrNull { it.code == code }
    }
}

/** One [kind] of restricted record. The module that owns the records declares one as a bean. */
interface RestrictedRecords {
    val kind: RestrictedKind

    /**
     * The record [id], when the current user sees that it exists, at a site they work at, and its
     * values are restricted; null otherwise.
     */
    fun find(id: UUID): RestrictedRecord?
}

data class RestrictedRecord(
    val siteId: SiteId,
    val visitNumber: String,
    /** Whether the current user sees its values anyway, by their role. */
    val seenByRole: Boolean,
)

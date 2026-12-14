package com.labos.catalog.internal.domain

import com.labos.platform.IllegalTransition
import java.time.Instant
import java.util.UUID

/** Where a lab test's mapping stands (REQ-CATL-003). */
internal enum class MappingStatus(
    val code: String,
) {
    /** Nothing proposed yet. */
    UNMAPPED("unmapped"),

    /** Waiting for the pathologist. */
    PROPOSED("proposed"),
    APPROVED("approved"),
    REJECTED("rejected"),
    ;

    companion object {
        fun fromCode(code: String): MappingStatus = entries.first { it.code == code }
    }
}

/**
 * One of the lab's own tests, as its test list names it, and the base test it maps to. A proposed
 * or approved mapping without a base test means the base catalogue has none.
 *
 * Only the pathologist approves or rejects, and only a proposal. Any change after that, a new
 * proposal or a new name, sends the mapping back for review.
 */
internal data class TestMapping(
    val id: UUID,
    val labCode: String,
    val labName: String,
    val status: MappingStatus,
    val baseTestCode: String?,
    /** Proposed by an exact name match at import, not by a person. */
    val suggested: Boolean,
    val proposedBy: UUID?,
    val proposedAt: Instant?,
    val reviewedBy: UUID?,
    val reviewedAt: Instant?,
    val reviewNote: String?,
    val version: Int,
) {
    /** Proposes [baseTest], or none when the base catalogue has no equivalent, for review. */
    fun propose(
        baseTest: String?,
        by: UUID?,
        at: Instant,
    ): TestMapping =
        copy(
            status = MappingStatus.PROPOSED,
            baseTestCode = baseTest,
            suggested = false,
            proposedBy = by,
            proposedAt = at,
            reviewedBy = null,
            reviewedAt = null,
            reviewNote = null,
        )

    fun approve(
        by: UUID,
        at: Instant,
        note: String?,
    ): TestMapping = reviewed(MappingStatus.APPROVED, by, at, note)

    fun reject(
        by: UUID,
        at: Instant,
        reason: String,
    ): TestMapping {
        if (reason.isBlank()) throw RejectionNeedsReason()
        return reviewed(MappingStatus.REJECTED, by, at, reason)
    }

    /**
     * The test under a new name from the lab's list: back to review with what was proposed, and
     * otherwise with [suggestion], or unmapped when there is none. Unchanged when the name is the same.
     */
    fun renamed(
        name: String,
        suggestion: String?,
        at: Instant,
    ): TestMapping =
        when {
            name == labName -> {
                this
            }

            status == MappingStatus.UNMAPPED || status == MappingStatus.REJECTED -> {
                if (suggestion == null) {
                    unmapped(name)
                } else {
                    copy(labName = name).propose(suggestion, by = null, at).copy(suggested = true)
                }
            }

            else -> {
                copy(labName = name).propose(baseTestCode, proposedBy, at).copy(suggested = suggested)
            }
        }

    private fun unmapped(name: String): TestMapping =
        copy(
            labName = name,
            status = MappingStatus.UNMAPPED,
            baseTestCode = null,
            suggested = false,
            proposedBy = null,
            proposedAt = null,
            reviewedBy = null,
            reviewedAt = null,
            reviewNote = null,
        )

    private fun reviewed(
        to: MappingStatus,
        by: UUID,
        at: Instant,
        note: String?,
    ): TestMapping {
        if (status != MappingStatus.PROPOSED) throw IllegalTransition(NOT_PROPOSED, status, to)
        return copy(status = to, reviewedBy = by, reviewedAt = at, reviewNote = note?.trim()?.ifEmpty { null })
    }

    companion object {
        const val NOT_PROPOSED = "CATALOG_MAPPING_NOT_PROPOSED"
        const val MAX_CODE = 64
        const val MAX_NAME = 200

        /** A test new from the lab's list, with [suggestion] proposed when there is one. */
        fun imported(
            id: UUID,
            code: String,
            name: String,
            suggestion: String?,
            at: Instant,
        ): TestMapping {
            val unmapped = TestMapping(id, code, name, MappingStatus.UNMAPPED, null, false, null, null, null, null, null, version = 1)
            return if (suggestion == null) unmapped else unmapped.propose(suggestion, by = null, at).copy(suggested = true)
        }
    }
}

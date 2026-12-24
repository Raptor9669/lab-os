package com.labos.quality.internal.domain

import com.labos.catalog.TestId
import com.labos.platform.SiteId
import com.labos.platform.StoredFile
import com.labos.platform.UserId
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/**
 * A site's NABL accreditation (REQ-QUAL-007, ADR-084): what its reports may claim while it is valid,
 * has its symbol, and isn't suspended.
 */
internal data class Accreditation(
    val id: UUID,
    val siteId: SiteId,
    val certificateNumber: String,
    val validFrom: LocalDate,
    val validUntil: LocalDate,
    val symbol: Symbol?,
    val suspension: Suspension?,
    val updatedAt: Instant,
    val version: Int,
) {
    /** Whether a report rendered on [day] may claim it. */
    fun claimableOn(day: LocalDate): Boolean = suspension == null && symbol != null && day in validFrom..validUntil

    fun statusOn(day: LocalDate): AccreditationStatus =
        when {
            suspension != null -> AccreditationStatus.SUSPENDED
            day < validFrom -> AccreditationStatus.NOT_YET_VALID
            day > validUntil -> AccreditationStatus.EXPIRED
            else -> AccreditationStatus.VALID
        }

    /** The symbol NABL issued to the lab, as stored, and its SHA-256. */
    class Symbol(
        val file: StoredFile,
        val sha256: ByteArray,
    )

    /** Why, since when and by whom no report may claim it. */
    data class Suspension(
        val at: Instant,
        val by: UserId,
        val reason: String,
    )

    companion object {
        /** NABL's certificate numbers, such as `MC-1234`: letters, digits, hyphens and slashes. */
        val CERTIFICATE = Regex("^[A-Za-z0-9][A-Za-z0-9/-]{0,29}$")
        const val MAX_REASON = 500
    }
}

internal enum class AccreditationStatus {
    VALID,
    NOT_YET_VALID,
    EXPIRED,
    SUSPENDED,
}

/** A test in an accreditation's scope, from when it was added until it was removed (REQ-QUAL-008). */
internal data class ScopeEntry(
    val testId: TestId,
    val addedAt: Instant,
    val addedBy: UserId,
    val removedAt: Instant?,
    val removedBy: UserId?,
)

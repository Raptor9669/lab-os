package com.labos.quality

import java.time.Instant
import java.util.UUID

/** A test's result with values an analyzer measured while its QC may have been out of control (ADR-126). It carries no values. */
data class MeasuredResult(
    /** Its ID in `results`. */
    val id: UUID,
    val sampleId: String,
    /** The codes of the parameters measured then, whose current values are still those. */
    val parameterCodes: List<String>,
    /** When the analyzer sent the last of them. */
    val measuredAt: Instant,
    /** When it was validated; null while it waits, held by the QC gate. */
    val validatedAt: Instant?,
)

/** Results an analyzer measured in a period, and whether there were more than could be read. */
data class MeasuredResultList(
    val results: List<MeasuredResult>,
    val more: Boolean,
)

/**
 * The results an analyzer measured in a period (ADR-126), which `results` provides. It checks no
 * permission: the use case calling it has checked its own.
 */
interface MeasuredResults {
    /**
     * The results of [subject]'s test whose current values of any of [parameterCodes] the analyzer
     * sent from [from] until before [until], oldest first, the latest [limit]. A cancelled test, or
     * one whose sample was rejected, isn't among them.
     */
    fun measured(
        subject: QcSubject,
        parameterCodes: Set<String>,
        from: Instant,
        until: Instant,
        limit: Int,
    ): MeasuredResultList
}

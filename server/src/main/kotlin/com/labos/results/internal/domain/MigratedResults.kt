package com.labos.results.internal.domain

import com.labos.catalog.TestId
import com.labos.identity.PatientId
import com.labos.platform.UserId
import java.math.BigDecimal
import java.time.Instant
import java.util.UUID

/**
 * A parameter's value from the lab's earlier system (ADR-093), as that system reported it: never
 * changed, and never reported, signed or sent as Lab OS's own.
 */
data class MigratedValue(
    val patientId: PatientId,
    val testId: TestId,
    val parameterCode: String,
    /** The accession or sample number the earlier system gave it. */
    val sourceReference: String,
    val collectedAt: Instant,
    val reported: String,
    /** The parameter's UCUM unit; null for a value reported as text. */
    val unit: String?,
    /** As the earlier system flagged it; Lab OS never works one out. */
    val flag: Flag?,
    val rangeLow: BigDecimal?,
    val rangeHigh: BigDecimal?,
) {
    /** What makes it the same row when a lab imports it again. */
    val key: MigratedKey get() = MigratedKey(sourceReference, testId, parameterCode)

    override fun toString(): String = "MigratedValue($sourceReference, $parameterCode)"
}

/** A migrated value's source reference, test and parameter, of which a lab has at most one. */
data class MigratedKey(
    val sourceReference: String,
    val testId: TestId,
    val parameterCode: String,
)

/** An import of earlier results, with its counts (ADR-093). */
data class HistoryImport(
    val id: UUID,
    val rows: Int,
    val added: Int,
    val known: Int,
    val importedAt: Instant,
    val importedBy: UserId,
)

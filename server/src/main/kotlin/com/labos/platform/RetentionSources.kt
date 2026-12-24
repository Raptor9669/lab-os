package com.labos.platform

import java.time.Instant
import java.util.UUID

/**
 * One kind of record the retention engine applies the schedule to (ADR-115, plan §4.7). The module
 * that owns the records declares one as a bean: only it knows its tables, and the engine alone
 * decides when to delete, after the lab's legal holds.
 */
interface RetentionSource {
    /** The kind of record, as `<module>.<records>`, such as `reporting.reports`. */
    val kind: String

    /** The retention schedule's entry for it, which must give a fixed period. */
    val scheduleKey: String

    /**
     * The current lab's records last kept from before [before], in ID order from after [after], at
     * most [limit]. A record still in use, such as a bill with money due, isn't among them.
     */
    fun pastPeriod(
        before: Instant,
        after: UUID?,
        limit: Int,
    ): List<RetainedRecord>

    /**
     * Deletes the records [ids] with everything that is part of them, and returns the files they
     * named, which the engine then removes. Runs in a transaction under the engine's own database
     * role, which reads and deletes only what the module's migration granted it.
     */
    fun delete(ids: Set<UUID>): List<StoredFile>
}

/** A record past its period. */
data class RetainedRecord(
    val id: UUID,
    /** The patient it is about, if any: a hold on them keeps it. */
    val patientId: UUID? = null,
    /** The visit whose report it is the evidence behind, if any: it is kept as long as that report (plan §4.7). */
    val evidenceForVisit: UUID? = null,
)

/** Which visits still have a report. The reporting module provides it. */
interface KeptReports {
    /** Those of [visits] with a report the lab still keeps. */
    fun visitsWithReports(visits: Set<UUID>): Set<UUID>
}

/** What the platform needs to know of patients to hold their records. The identity module provides it. */
interface HeldPatients {
    /** The lab's patient IDs, as staff know them, of those of [patients] the lab has. */
    fun numbers(patients: Set<UUID>): Map<UUID, String>

    /** Every record of the people [patients] are, merged ones included, since a hold is on the person (ADR-059). */
    fun recordsOf(patients: Set<UUID>): Set<UUID>
}

package com.labos.platform.internal.retention

import com.labos.platform.UserId
import java.time.Instant
import java.util.UUID

/** A hold on one patient's records, or on every record of one entry of the schedule (ADR-115). */
internal data class LegalHold(
    val id: UUID,
    val patientId: UUID?,
    val scheduleKey: String?,
    val reason: String,
    val reference: String?,
    val placedAt: Instant,
    val placedBy: UserId,
    val release: Release? = null,
) {
    data class Release(
        val at: Instant,
        val by: UserId,
        val reason: String,
    )
}

/** What the lab's holds in force keep. */
internal data class HeldRecords(
    val patients: Set<UUID>,
    val scheduleKeys: Set<String>,
)

/** One run of the engine: how many records of each kind were past their period, held and deleted. */
internal data class RetentionRun(
    val id: UUID,
    val startedAt: Instant,
    val finishedAt: Instant,
    val deleting: Boolean,
    val kinds: List<Kind>,
) {
    data class Kind(
        val kind: String,
        val scheduleKey: String,
        val confirmed: Boolean,
        val pastPeriod: Int,
        val held: Int,
        val deleted: Int,
    )
}

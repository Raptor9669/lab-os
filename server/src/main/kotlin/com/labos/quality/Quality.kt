package com.labos.quality

import com.labos.catalog.TestId
import com.labos.instruments.AnalyzerId
import java.time.Instant

/** A test on an analyzer: what QC is run for, and what a violation holds. */
data class QcSubject(
    val analyzerId: AnalyzerId,
    val testId: TestId,
)

/** A result of [subject]'s test as its analyzer measured it, [at] when. */
data class QcMeasured(
    val subject: QcSubject,
    val at: Instant,
)

/** What QC says of a measured result (ADR-083, ADR-145); one that [holds] isn't validated. */
enum class QcStanding(
    val holds: Boolean,
) {
    GOOD(holds = false),

    /** No run passed in the hours the lab asks for, and it only warns. */
    MISSING(holds = false),

    /** No run passed in the hours the lab asks for, and results wait for one. */
    MISSING_HELD(holds = true),

    /** A violation is open. */
    FAILED(holds = true),
}

/**
 * The QC gate (plan §3.2, ADR-083), for the module that validates results. It checks no permission:
 * the use case calling it has checked its own.
 */
interface Quality {
    /**
     * What QC says of each of [measured]: a violation open on its test, or on one that shares a code
     * with it on the analyzer (ADR-144), or no run of either that passed in time (ADR-145).
     */
    fun standing(measured: Collection<QcMeasured>): Map<QcMeasured, QcStanding>
}

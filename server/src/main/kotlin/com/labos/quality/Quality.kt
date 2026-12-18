package com.labos.quality

import com.labos.catalog.TestId
import com.labos.instruments.AnalyzerId

/** A test on an analyzer: what QC is run for, and what a violation holds. */
data class QcSubject(
    val analyzerId: AnalyzerId,
    val testId: TestId,
)

/**
 * The QC gate (plan §3.2, ADR-083), for the module that validates results. It checks no permission:
 * the use case calling it has checked its own.
 */
interface Quality {
    /** Of [subjects], those QC holds: with a violation open, so their results aren't validated. */
    fun held(subjects: Collection<QcSubject>): Set<QcSubject>
}

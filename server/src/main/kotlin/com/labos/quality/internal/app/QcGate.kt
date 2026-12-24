package com.labos.quality.internal.app

import com.labos.instruments.AnalyzerId
import com.labos.instruments.Analyzers
import com.labos.platform.Entitlements
import com.labos.quality.QcMeasured
import com.labos.quality.QcStanding
import com.labos.quality.QcSubject
import com.labos.quality.Quality
import com.labos.quality.internal.QualityFeatures
import com.labos.quality.internal.db.QcRunRepository
import com.labos.quality.internal.db.QcSetupRepository
import com.labos.quality.internal.domain.SharedCodes
import com.labos.quality.internal.domain.WhenQcMissing
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Instant

/**
 * The QC gate: a test on an analyzer is held while one of its violations is open (REQ-QUAL-005), and,
 * as the lab chose, warned about or held when no run passed in time (REQ-QUAL-017). Tests that share
 * a code on the analyzer share its QC (ADR-144).
 */
@Service
internal class QcGate(
    private val runs: QcRunRepository,
    private val setup: QcSetupRepository,
    private val analyzers: Analyzers,
    private val entitlements: Entitlements,
) : Quality {
    @Transactional(readOnly = true)
    override fun standing(measured: Collection<QcMeasured>): Map<QcMeasured, QcStanding> {
        if (measured.isEmpty()) return emptyMap()
        val codes = measured.map { it.subject.analyzerId }.toSet().associateWith { SharedCodes(analyzers.codes(it)) }
        val checkedWith = measured.map { it.subject }.toSet().associateWith { it.checkedWith(codes) }
        val held = runs.held(checkedWith.values.flatten().toSet())
        val missing = missing(measured, checkedWith)
        return measured.associateWith { each ->
            when {
                checkedWith.getValue(each.subject).any { it in held } -> QcStanding.FAILED
                else -> missing[each] ?: QcStanding.GOOD
            }
        }
    }

    /** Those of [measured] no run passed for in time, unless the lab ignores it or its plan has no QC. */
    private fun missing(
        measured: Collection<QcMeasured>,
        checkedWith: Map<QcSubject, Set<QcSubject>>,
    ): Map<QcMeasured, QcStanding> {
        val requirement = setup.requirement()
        if (requirement.whenMissing == WhenQcMissing.IGNORE || !entitlements.includes(QualityFeatures.QC)) return emptyMap()
        val standing = if (requirement.whenMissing == WhenQcMissing.HOLD) QcStanding.MISSING_HELD else QcStanding.MISSING
        // A run after the result was measured says as much of it: only runs too long before don't count.
        val latest: Map<QcSubject, Instant> = runs.latestPassed(checkedWith.values.flatten().toSet())
        return measured
            .filterNot { each ->
                checkedWith.getValue(each.subject).any { subject -> latest[subject]?.isBefore(requirement.since(each.at)) == false }
            }.associateWith { standing }
    }

    private fun QcSubject.checkedWith(codes: Map<AnalyzerId, SharedCodes>): Set<QcSubject> =
        codes.getValue(analyzerId).testsWith(testId).map { QcSubject(analyzerId, it) }.toSet()
}

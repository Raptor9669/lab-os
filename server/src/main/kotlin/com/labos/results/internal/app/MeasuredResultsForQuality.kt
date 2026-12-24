package com.labos.results.internal.app

import com.labos.instruments.InstrumentResults
import com.labos.quality.MeasuredResult
import com.labos.quality.MeasuredResultList
import com.labos.quality.MeasuredResults
import com.labos.quality.QcSubject
import com.labos.results.internal.db.MeasuredValueRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Instant

/**
 * The results an analyzer measured in a period, for `quality` after a QC failure (ADR-126). The time
 * is when the agent received the value, which for a PC that was offline is before it was recorded.
 */
@Service
internal class MeasuredResultsForQuality(
    private val values: MeasuredValueRepository,
    private val instruments: InstrumentResults,
) : MeasuredResults {
    @Transactional(readOnly = true)
    override fun measured(
        subject: QcSubject,
        parameterCodes: Set<String>,
        from: Instant,
        until: Instant,
        limit: Int,
    ): MeasuredResultList {
        val recorded = values.recordedSince(subject.analyzerId, subject.testId, parameterCodes, from, MOST_VALUES + 1)
        val received = instruments.find(recorded.map { it.instrumentResultId })
        val results =
            recorded
                .take(MOST_VALUES)
                .mapNotNull { value -> received[value.instrumentResultId]?.let { value to it.receivedAt } }
                .filter { (_, at) -> !at.isBefore(from) && at.isBefore(until) }
                .groupBy { (value, _) -> value.testResultId }
                .map { (id, measured) ->
                    val (value, _) = measured.first()
                    MeasuredResult(
                        id = id,
                        sampleId = value.sampleId,
                        parameterCodes = measured.map { (each, _) -> each.parameterCode }.sorted(),
                        measuredAt = measured.maxOf { (_, at) -> at },
                        validatedAt = value.validatedAt,
                    )
                }.sortedBy { it.measuredAt }
        return MeasuredResultList(results.takeLast(limit), more = results.size > limit || recorded.size > MOST_VALUES)
    }

    private companion object {
        /** The most values read for one list. */
        const val MOST_VALUES = 5000
    }
}

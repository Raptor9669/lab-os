package com.labos.instruments.internal.app

import com.labos.connect.AnalyzerMessageReceiver
import com.labos.connect.DeviceMessageRefused
import com.labos.connect.protocol.AnalyzerMessage
import com.labos.instruments.AnalyzerId
import com.labos.instruments.InstrumentResult
import com.labos.instruments.InstrumentResultId
import com.labos.instruments.InstrumentResults
import com.labos.instruments.QcMeasurement
import com.labos.instruments.QcMeasurements
import com.labos.instruments.events.InstrumentResultReceived
import com.labos.instruments.events.QcResultReceived
import com.labos.instruments.events.UnmatchedResultQueued
import com.labos.instruments.internal.db.AcceptedSampleRepository
import com.labos.instruments.internal.db.AnalyzerMappingRepository
import com.labos.instruments.internal.db.AnalyzerRepository
import com.labos.instruments.internal.db.InstrumentMessageRepository
import com.labos.instruments.internal.db.StoredMessage
import com.labos.instruments.internal.db.StoredResult
import com.labos.instruments.internal.domain.Analyzer
import com.labos.instruments.internal.domain.ResultMatching
import com.labos.instruments.internal.domain.ResultOutcome
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.DeviceId
import com.labos.platform.Ids
import com.labos.platform.Purpose
import com.labos.platform.TenantContext
import com.labos.platform.TenantEvent
import com.labos.platform.nowMicros
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Instant
import java.util.UUID

/**
 * Stores each message an analyzer's device sends (REQ-INST-008, REQ-INST-009, ADR-043): once,
 * with its frames as received, and each result matched through the analyzer's approved mappings
 * to an accepted sample's ordered test. A live analyzer's matched results are announced; a new
 * analyzer's are held; those for an unknown sample ID join the unmatched queue.
 */
@Service
internal class AnalyzerMessageImport(
    private val analyzers: AnalyzerRepository,
    private val mappings: AnalyzerMappingRepository,
    private val samples: AcceptedSampleRepository,
    private val messages: InstrumentMessageRepository,
    private val auditLog: AuditLog,
    private val events: ApplicationEventPublisher,
    private val clock: Clock,
) : AnalyzerMessageReceiver,
    InstrumentResults,
    QcMeasurements {
    @Transactional(propagation = Propagation.MANDATORY)
    override fun received(
        device: DeviceId,
        messageId: UUID,
        message: AnalyzerMessage,
    ) {
        val analyzer =
            analyzers.find(AnalyzerId(message.analyzer))?.takeIf { it.settings.deviceId == device }
                ?: throw DeviceMessageRefused("The analyzer isn't one this device reaches")
        if (messages.stored(device, messageId)) return
        val frames =
            try {
                message.frameBytes()
            } catch (notBase64: IllegalArgumentException) {
                throw DeviceMessageRefused("The frames aren't base64", notBase64)
            }
        val live = analyzer.liveAt(message.receivedAt)
        val mapped = mappings.approved(listOf(analyzer.id))[analyzer.id].orEmpty().groupBy { it.code }
        val known = samples.find(message.results.map { it.sampleId }.toSet())
        val results =
            message.results.map { line ->
                StoredResult(InstrumentResultId(Ids.new()), line, ResultMatching.match(line, live, mapped, known[line.sampleId]))
            }
        val now = clock.nowMicros()
        val stored =
            StoredMessage(Ids.new(), analyzer.id, device, messageId, message.receivedAt, now, frames, message.queries, message.problem)
        messages.insert(stored, results)
        auditLog.record(
            AuditEntry(
                "instruments.message.stored",
                "instruments.instrument-message",
                stored.id,
                Purpose.CARE,
                detail =
                    mapOf("analyzer" to analyzer.id.value, "queries" to message.queries.size) +
                        results.groupingBy { it.match.outcome.code }.eachCount(),
            ),
        )
        results.mapNotNull { announcement(it, analyzer, now) }.forEach(events::publishEvent)
        // As patients' results do, QC values count only once the interface is validated (ADR-123).
        if (live && results.any { it.match.outcome == ResultOutcome.QUALITY_CONTROL }) {
            events.publishEvent(QcResultReceived(Ids.new(), TenantContext.current(), now, stored.id, analyzer.id))
        }
    }

    @Transactional(readOnly = true)
    override fun find(id: InstrumentResultId): InstrumentResult? = messages.received(id)

    @Transactional(readOnly = true)
    override fun find(ids: Collection<InstrumentResultId>): Map<InstrumentResultId, InstrumentResult> = messages.received(ids)

    @Transactional(propagation = Propagation.MANDATORY)
    override fun takeBack(ids: Set<InstrumentResultId>) {
        val now = clock.nowMicros()
        messages.takeBack(ids, now).forEach { back ->
            val analyzer = checkNotNull(analyzers.find(back.analyzerId)) { "A result's analyzer is the lab's" }
            auditLog.record(
                AuditEntry(
                    "instruments.result.taken-back",
                    "instruments.instrument-result",
                    back.result.id.value,
                    Purpose.CARE,
                    detail = mapOf("analyzer" to analyzer.id.value),
                ),
            )
            events.publishEvent(
                UnmatchedResultQueued(Ids.new(), TenantContext.current(), now, back.result.id, analyzer.id, analyzer.siteId),
            )
        }
    }

    @Transactional(readOnly = true)
    override fun inMessage(messageId: UUID): List<QcMeasurement> = messages.qc(messageId)

    private fun announcement(
        result: StoredResult,
        analyzer: Analyzer,
        at: Instant,
    ): TenantEvent? {
        val match = result.match
        return when (match.outcome) {
            ResultOutcome.RECEIVED -> {
                val test = checkNotNull(match.test) { "A received result matched a test" }
                InstrumentResultReceived(
                    Ids.new(),
                    TenantContext.current(),
                    at,
                    result.id,
                    analyzer.id,
                    checkNotNull(match.specimenId) { "A received result matched a sample" },
                    test.orderItemId,
                    test.testVersionId,
                    checkNotNull(match.parameterCode) { "A received result matched a parameter" },
                )
            }

            ResultOutcome.UNMATCHED -> {
                UnmatchedResultQueued(Ids.new(), TenantContext.current(), at, result.id, analyzer.id, analyzer.siteId)
            }

            else -> {
                null
            }
        }
    }
}

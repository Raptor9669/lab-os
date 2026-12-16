package com.labos.instruments.internal.app

import com.labos.instruments.InstrumentResultId
import com.labos.instruments.events.InstrumentResultReceived
import com.labos.instruments.internal.InstrumentsFeatures
import com.labos.instruments.internal.InstrumentsPermissions
import com.labos.instruments.internal.db.AcceptedSampleRepository
import com.labos.instruments.internal.db.AnalyzerMappingRepository
import com.labos.instruments.internal.db.AnalyzerRepository
import com.labos.instruments.internal.db.InstrumentMessageRepository
import com.labos.instruments.internal.db.ResultInMessage
import com.labos.instruments.internal.db.StoredResult
import com.labos.instruments.internal.domain.Analyzer
import com.labos.instruments.internal.domain.InvalidDismissal
import com.labos.instruments.internal.domain.ResultMatching
import com.labos.instruments.internal.domain.ResultNotOrdered
import com.labos.instruments.internal.domain.ResultOutcome
import com.labos.instruments.internal.domain.ResultResolved
import com.labos.instruments.internal.domain.ResultUnmapped
import com.labos.instruments.internal.domain.SampleUnknown
import com.labos.platform.ActorContext
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.Entitlements
import com.labos.platform.FieldError
import com.labos.platform.Ids
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import com.labos.platform.TenantContext
import com.labos.platform.nowMicros
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/**
 * Resolves the unmatched queue (REQ-INST-011, ADR-044): a technologist names the sample a result
 * belongs to, and it is matched again exactly as the import would match it, or dismisses it with a
 * reason. Its exact text never changes, and it is never deleted.
 */
@Service
internal class ResolveUnmatchedResults(
    private val entitlements: Entitlements,
    private val policy: Policy,
    private val analyzers: AnalyzerRepository,
    private val mappings: AnalyzerMappingRepository,
    private val samples: AcceptedSampleRepository,
    private val messages: InstrumentMessageRepository,
    private val auditLog: AuditLog,
    private val events: ApplicationEventPublisher,
    private val clock: Clock,
) {
    @Transactional
    fun assign(
        id: InstrumentResultId,
        sampleId: String,
    ): StoredResult {
        val (entry, analyzer) = unmatched(id)
        val sample = samples.find(setOf(sampleId.trim()))[sampleId.trim()] ?: throw SampleUnknown()
        val mapped = mappings.approved(listOf(analyzer.id))[analyzer.id].orEmpty().associateBy { it.code }
        val line = entry.result.line.copy(sampleId = sample.sampleId)
        val match = ResultMatching.match(line, analyzer.liveAt(entry.receivedAt), mapped, sample)
        when (match.outcome) {
            ResultOutcome.UNMAPPED -> throw ResultUnmapped()
            ResultOutcome.NOT_ORDERED -> throw ResultNotOrdered()
            ResultOutcome.RECEIVED, ResultOutcome.HELD -> Unit
            else -> error("An unmatched result for a known sample matches, or is unmapped or not ordered")
        }
        val now = clock.nowMicros()
        messages.resolve(id, match, now, staff())
        auditLog.record(
            AuditEntry(
                "instruments.result.assigned",
                ENTITY,
                id.value,
                Purpose.CARE,
                detail = mapOf("analyzer" to analyzer.id.value, "specimen" to sample.specimenId.value, "outcome" to match.outcome),
            ),
        )
        if (match.outcome == ResultOutcome.RECEIVED) {
            val test = checkNotNull(match.test) { "A received result matched a test" }
            events.publishEvent(
                InstrumentResultReceived(
                    Ids.new(),
                    TenantContext.current(),
                    now,
                    id,
                    analyzer.id,
                    sample.specimenId,
                    test.orderItemId,
                    test.testVersionId,
                    checkNotNull(match.parameterCode) { "A received result matched a parameter" },
                ),
            )
        }
        return checkNotNull(messages.find(id)).result
    }

    @Transactional
    fun dismiss(
        id: InstrumentResultId,
        reason: String,
    ): StoredResult {
        val note = reason.trim()
        if (note.isEmpty() || note.length > MAX_REASON || CONTROL.containsMatchIn(note)) {
            throw InvalidDismissal(listOf(FieldError("reason", "Format")))
        }
        val (_, analyzer) = unmatched(id)
        messages.dismiss(id, note, clock.nowMicros(), staff())
        auditLog.record(
            AuditEntry(
                "instruments.result.dismissed",
                ENTITY,
                id.value,
                Purpose.CARE,
                detail =
                    mapOf("analyzer" to analyzer.id.value),
            ),
        )
        return checkNotNull(messages.find(id)).result
    }

    /** [id] and its analyzer, locked, once the staff member may resolve it and it is still unmatched. */
    private fun unmatched(id: InstrumentResultId): Pair<ResultInMessage, Analyzer> {
        entitlements.require(InstrumentsFeatures.ANALYZERS)
        policy.require(InstrumentsPermissions.RESOLVE_RESULTS, Purpose.CARE)
        val entry = messages.lockAndFind(id)
        val analyzer =
            entry?.let { analyzers.find(it.analyzerId) }?.takeIf { policy.allows(InstrumentsPermissions.RESOLVE_RESULTS, it.siteId) }
                ?: throw ResourceNotFound("instrument-result")
        if (checkNotNull(entry).result.match.outcome != ResultOutcome.UNMATCHED) throw ResultResolved()
        return entry to analyzer
    }

    private fun staff() = checkNotNull(ActorContext.current().userId) { "Staff resolve the unmatched queue" }

    private companion object {
        const val ENTITY = "instruments.instrument-result"
        const val MAX_REASON = 500
        val CONTROL = Regex("""\p{Cntrl}""")
    }
}

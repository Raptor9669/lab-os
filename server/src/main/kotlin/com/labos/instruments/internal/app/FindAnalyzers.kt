package com.labos.instruments.internal.app

import com.labos.instruments.AnalyzerId
import com.labos.instruments.internal.InstrumentsPermissions
import com.labos.instruments.internal.db.AnalyzerMappingRepository
import com.labos.instruments.internal.db.AnalyzerRepository
import com.labos.instruments.internal.db.InstrumentMessageRepository
import com.labos.instruments.internal.db.MessageRecord
import com.labos.instruments.internal.db.ResultInMessage
import com.labos.instruments.internal.domain.Analyzer
import com.labos.instruments.internal.domain.TestMapping
import com.labos.platform.Listing
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** An analyzer with its mappings, as staff see it. */
data class AnalyzerDetails(
    val analyzer: Analyzer,
    val mappings: List<TestMapping>,
)

/** A result in the unmatched queue, with the analyzer that sent it. */
internal data class QueuedResult(
    val unmatched: ResultInMessage,
    val analyzer: Analyzer,
)

/**
 * The lab's analyzers, their mappings and what they sent (REQ-INST-005, REQ-INST-008): each
 * staff member sees those at the sites they work at.
 */
@Service
internal class FindAnalyzers(
    private val policy: Policy,
    private val analyzers: AnalyzerRepository,
    private val mappings: AnalyzerMappingRepository,
    private val messages: InstrumentMessageRepository,
) {
    /** Every analyzer at the sites the staff member works at, retired ones last, by name. */
    @Transactional(readOnly = true)
    fun analyzers(): List<Analyzer> {
        policy.require(InstrumentsPermissions.VIEW_ANALYZERS, Purpose.QUALITY)
        return analyzers.all().filter { policy.allows(InstrumentsPermissions.VIEW_ANALYZERS, it.siteId) }
    }

    @Transactional(readOnly = true)
    fun analyzer(id: AnalyzerId): AnalyzerDetails {
        policy.require(InstrumentsPermissions.VIEW_ANALYZERS, Purpose.QUALITY)
        val analyzer = seen(id, InstrumentsPermissions.VIEW_ANALYZERS)
        return AnalyzerDetails(analyzer, mappings.of(analyzer.id))
    }

    /** [id]'s latest messages, newest first, each with its frames as received and what became of each result. */
    @Transactional(readOnly = true)
    fun messages(id: AnalyzerId): List<MessageRecord> {
        policy.require(InstrumentsPermissions.VIEW_MESSAGES, Purpose.CARE)
        return messages.latest(seen(id, InstrumentsPermissions.VIEW_MESSAGES).id, LATEST_MESSAGES)
    }

    /** The unmatched queue at the sites the staff member works at, oldest first. */
    @Transactional(readOnly = true)
    fun unmatched(): Listing<QueuedResult> {
        policy.require(InstrumentsPermissions.VIEW_MESSAGES, Purpose.CARE)
        val byId = analyzers.all().filter { policy.allows(InstrumentsPermissions.VIEW_MESSAGES, it.siteId) }.associateBy { it.id }
        if (byId.isEmpty()) return Listing.none()
        return Listing.first(UNMATCHED_SHOWN) { messages.unmatched(byId.keys, it) }.map { found ->
            found.map { QueuedResult(it, byId.getValue(it.analyzerId)) }
        }
    }

    private fun seen(
        id: AnalyzerId,
        permission: String,
    ): Analyzer = analyzers.find(id)?.takeIf { policy.allows(permission, it.siteId) } ?: throw ResourceNotFound("analyzer")

    private companion object {
        const val LATEST_MESSAGES = 50
        const val UNMATCHED_SHOWN = 500
    }
}

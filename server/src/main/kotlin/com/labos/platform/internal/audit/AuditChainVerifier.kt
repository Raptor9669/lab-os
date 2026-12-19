package com.labos.platform.internal.audit

import com.labos.platform.TenantContext
import com.labos.platform.TenantId
import com.labos.platform.internal.db.jooq.Tables.AUDIT_ANCHOR
import com.labos.platform.internal.db.jooq.Tables.AUDIT_CHAIN
import com.labos.platform.internal.db.jooq.Tables.AUDIT_EVENT
import com.labos.platform.internal.db.jooq.tables.records.AuditAnchorRecord
import com.labos.platform.internal.db.jooq.tables.records.AuditEventRecord
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Instant
import java.time.OffsetDateTime

/**
 * The outcome of verifying one tenant's audit chain. Problems name sequence numbers, never content.
 * Events not yet sealed are counted, as the chain doesn't cover them yet, and the newest event of
 * all, sealed or not, shows how recent the data is.
 */
data class ChainVerification(
    val tenantId: TenantId,
    val eventsChecked: Long,
    val anchorsChecked: Int,
    val problems: List<String>,
    val unsealedEvents: Long = 0,
    val newestEventAt: Instant? = null,
) {
    val valid: Boolean get() = problems.isEmpty()
}

/**
 * Checks a tenant's chain from the first event against the chain head and every anchor
 * (implementation guide §6.6).
 *
 * Each event must hash to its stored hash from its own content and the hash it links to, and must
 * link to the stored hash of the event before it. So a changed event fails its own hash, a removed
 * or reordered one breaks a link, and each is reported where it happened. An intruder who rewrites
 * every hash after a change leaves a consistent chain, which then disagrees with the anchors kept in
 * write-once storage.
 */
@Service
internal class AuditChainVerifier(
    private val dsl: DSLContext,
    private val hashing: AuditHashing,
    private val store: AuditAnchorStore,
) {
    @Transactional(readOnly = true)
    fun verifyCurrentTenant(): ChainVerification {
        val tenantId = TenantContext.current()
        val problems = ProblemList()
        val anchors = dsl.selectFrom(AUDIT_ANCHOR).orderBy(AUDIT_ANCHOR.SEQ).fetch()
        val walk = ChainWalk(anchoredSeqs = anchors.mapTo(HashSet()) { it.seq })

        dsl
            .selectFrom(AUDIT_EVENT)
            .where(AUDIT_EVENT.SEQ.isNotNull)
            .orderBy(AUDIT_EVENT.SEQ)
            .fetchSize(FETCH_SIZE)
            .fetchLazy()
            .use { cursor -> cursor.forEach { event -> checkEvent(event, walk, problems) } }
        checkHead(walk, problems)
        anchors.forEach { anchor -> checkAnchor(anchor, walk.hashesAtAnchors[anchor.seq], problems) }

        val unsealed = dsl.fetchCount(AUDIT_EVENT, AUDIT_EVENT.SEQ.isNull).toLong()
        val newest = dsl.select(DSL.max(AUDIT_EVENT.OCCURRED_AT)).from(AUDIT_EVENT).fetchOne(0, OffsetDateTime::class.java)
        return ChainVerification(tenantId, walk.eventsChecked, anchors.size, problems.toList(), unsealed, newest?.toInstant())
    }

    private fun checkEvent(
        event: AuditEventRecord,
        walk: ChainWalk,
        problems: ProblemList,
    ) {
        val seq = event.seq ?: error("unreachable: query selects sealed events only")
        val expectedSeq = walk.lastSeq + 1
        if (seq != expectedSeq) {
            problems += "Expected seq $expectedSeq but found $seq: events are missing"
        }
        if (!event.prevHash.contentEqualsNullable(walk.lastHash)) {
            problems += "Event $seq does not link to the event before it"
        }
        if (!hashing.chainHash(event.prevHash, event.content(seq)).contentEquals(event.hash)) {
            problems += "Event $seq does not match its hash: its content changed"
        }
        walk.advance(seq, event.hash)
    }

    private fun checkHead(
        walk: ChainWalk,
        problems: ProblemList,
    ) {
        val head = dsl.selectFrom(AUDIT_CHAIN).fetchOne()
        when {
            head == null && walk.eventsChecked > 0 -> {
                problems += "Sealed events exist but the chain head is missing"
            }

            head != null && (head.lastSeq != walk.lastSeq || !head.lastHash.contentEqualsNullable(walk.lastHash)) -> {
                problems += "The chain head (seq ${head.lastSeq}) does not match the last sealed event (seq ${walk.lastSeq})"
            }
        }
    }

    private fun checkAnchor(
        anchor: AuditAnchorRecord,
        chainHash: ByteArray?,
        problems: ProblemList,
    ) {
        if (!anchor.hash.contentEqualsNullable(chainHash)) {
            problems += "Anchor at seq ${anchor.seq} does not match the recomputed chain"
        }
        val stored = store.read(anchor.location)
        if (stored == null || stored.seq != anchor.seq || !stored.hash.contentEquals(anchor.hash)) {
            problems += "Anchor at seq ${anchor.seq} differs from the copy in write-once storage"
        }
    }

    /** How far a walk along the chain has come, and the stored hashes at anchored positions. */
    private class ChainWalk(
        private val anchoredSeqs: Set<Long>,
    ) {
        var eventsChecked = 0L
            private set
        var lastSeq = 0L
            private set
        var lastHash: ByteArray? = null
            private set
        val hashesAtAnchors = HashMap<Long, ByteArray>()

        fun advance(
            seq: Long,
            hash: ByteArray,
        ) {
            eventsChecked += 1
            lastSeq = seq
            lastHash = hash
            if (seq in anchoredSeqs) hashesAtAnchors[seq] = hash
        }
    }

    /** Collects problems, keeping the first few hundred so a badly broken chain still reports. */
    private class ProblemList {
        private val problems = ArrayList<String>()

        operator fun plusAssign(problem: String) {
            if (problems.size < MAX_PROBLEMS) problems += problem
        }

        fun toList(): List<String> = problems.toList()
    }

    private companion object {
        const val FETCH_SIZE = 1_000
        const val MAX_PROBLEMS = 200

        fun ByteArray?.contentEqualsNullable(other: ByteArray?): Boolean =
            if (this == null || other == null) this == null && other == null else contentEquals(other)
    }
}

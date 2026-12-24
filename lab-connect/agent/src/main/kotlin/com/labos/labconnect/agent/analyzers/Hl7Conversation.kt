package com.labos.labconnect.agent.analyzers

import com.labos.astm.Line
import com.labos.astm.MessageError
import com.labos.astm.Reading
import com.labos.astm.Received
import com.labos.connect.protocol.AnalyzerSetup
import com.labos.connect.protocol.HostQuery
import com.labos.hl7.Hl7Message
import com.labos.hl7.Hl7Outcome
import com.labos.hl7.Mllp
import com.labos.hl7.MllpReceiver
import com.labos.hl7.SampleQuery
import com.labos.hl7.read
import org.slf4j.LoggerFactory
import java.io.EOFException
import java.time.Clock
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.UUID

/**
 * One connection's worth of an analyzer's HL7 v2 results over MLLP (ADR-125). Each message is kept
 * in the [journal] before it is acknowledged, so an analyzer told its results are safe is told the
 * truth. A message sent again because its acknowledgement was lost is answered again and kept once.
 * An analyzer that asks for a sample's tests is answered from the [cache], and told them on the
 * [orderLine], when its dialect has one (ADR-134).
 */
internal class Hl7Conversation(
    private val line: Line,
    private val analyzer: AnalyzerSetup,
    private val cache: OrderCacheStore,
    journal: AnalyzerJournal,
    private val clock: Clock,
    private val zone: ZoneId = ZoneId.systemDefault(),
    private val orderLine: OrderLine? = null,
) : Conversation {
    private val dialect = checkNotNull(analyzer.hl7) { "Analyzer ${analyzer.id} doesn't speak HL7" }
    private val receiver = MllpReceiver()
    private val keeper = MessageKeeper(analyzer, journal, clock)
    private var answered: Answered? = null
    private var sent = 0

    override fun run(running: () -> Boolean) {
        try {
            while (running()) {
                val byte = line.read(Conversation.POLL)
                val now = clock.instant()
                val received = if (byte == null) receiver.checkTimeout(now) else receiver.accept(byte, now)
                received?.let(::take)
            }
        } catch (_: EOFException) {
            log.info("Analyzer {} closed the connection", analyzer.name)
        } finally {
            receiver.interrupt()?.let(::take)
            orderLine?.finish()
        }
    }

    private fun take(received: Received) {
        // With no checksum, a message cut short may have lost the end of a value: it is kept, but nothing is
        // read from it. It isn't acknowledged, so the analyzer sends it again.
        if (!received.complete) {
            keeper.keep(received, emptyList(), emptyList(), listOf(MessageKeeper.CUT_SHORT))
            return
        }
        val before = answered
        if (before != null && before.received.frames.contentEquals(received.frames)) {
            log.info("Analyzer {} sent a message again; it is answered again", analyzer.name)
            answer(before)
            return
        }
        val message =
            try {
                Hl7Message.parse(received.text)
            } catch (error: MessageError) {
                // It has no header to answer.
                keeper.keep(received, emptyList(), emptyList(), listOf("The message couldn't be read: ${error.message}"))
                return
            }
        if (message.acknowledges) return
        val query = if (orderLine == null) null else SampleQuery.of(message)
        val (outcome, problem) = judge(received, message, query)
        val accepted = outcome == Hl7Outcome.ACCEPTED
        val reading = if (accepted && query == null) dialect.read(message) else Reading(emptyList(), emptyList())
        val queries =
            if (accepted && query != null) {
                listOf(HostQuery(query.record, query.sampleId, cache.tests(analyzer.id, query.sampleId).orEmpty()))
            } else {
                emptyList()
            }
        keeper.keep(received, reading.results, queries, listOfNotNull(problem))
        log.info("Analyzer {} sent {} results and {} host queries", analyzer.name, reading.results.size, queries.size)
        answer(Answered(received, message, query, outcome, problem).also { answered = it })
        // Once: an order sent twice would run the test twice, or be refused.
        if (query != null) queries.forEach { order(query, it.tests) }
    }

    /** Tells the analyzer the [tests] of the sample it asked for. */
    private fun order(
        query: SampleQuery,
        tests: List<String>,
    ) {
        val orders = checkNotNull(dialect.orders) { "Analyzer ${analyzer.id} is told no tests" }
        checkNotNull(orderLine).send(query.ordered(tests, orders, nextId(), now()) { UUID.randomUUID().toString() })
    }

    private fun judge(
        received: Received,
        message: Hl7Message,
        query: SampleQuery?,
    ): Pair<Hl7Outcome, String?> =
        when {
            received.truncated -> {
                Hl7Outcome.REJECTED to
                    "The message was over ${MllpReceiver.DEFAULT_MAX_BYTES / MessageKeeper.KIB} KiB; only its start was kept"
            }

            query?.refusal != null -> {
                Hl7Outcome.REJECTED to query.refusal
            }

            query == null && !message.hasResults -> {
                Hl7Outcome.REJECTED to "Lab Connect takes only results over HL7, not ${message.type}^${message.trigger}"
            }

            message.unreadable.isNotEmpty() -> {
                Hl7Outcome.ERROR to "The message couldn't be read: segment ${message.unreadable.first()} isn't one"
            }

            else -> {
                Hl7Outcome.ACCEPTED to null
            }
        }

    private fun answer(answered: Answered) {
        // A question that didn't come whole is answered as any other message, with what was wrong.
        val query = answered.query?.takeIf { it.refusal == answered.problem }
        val replies =
            if (query != null) {
                listOf(query.answered(nextId(), now()))
            } else {
                answered.message.acknowledgements(answered.outcome, nextId(), now(), answered.problem)
            }
        replies.forEach { line.write(Mllp.frame(it)) }
    }

    /** Unique for the analyzer, and within the 20 characters early versions allow. */
    private fun nextId(): String = "${clock.instant().toEpochMilli()}-${++sent % MAX_SENT}"

    private fun now(): LocalDateTime = LocalDateTime.ofInstant(clock.instant(), zone)

    /** A message, and what it was answered. */
    private class Answered(
        val received: Received,
        val message: Hl7Message,
        val query: SampleQuery?,
        val outcome: Hl7Outcome,
        val problem: String?,
    )

    private companion object {
        const val MAX_SENT = 1000
        val log = LoggerFactory.getLogger(Hl7Conversation::class.java)
    }
}

package com.labos.labconnect.agent.analyzers

import com.labos.astm.Received
import com.labos.hl7.Hl7Message
import com.labos.hl7.Mllp
import com.labos.hl7.MllpReceiver
import com.labos.hl7.OrdersAnswer
import org.slf4j.LoggerFactory
import java.io.EOFException
import java.io.IOException
import java.net.InetSocketAddress
import java.time.Clock
import java.time.Duration
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * The connection an analyzer takes its orders on, apart from the one it asks and reports on, as
 * IHE's LAW profile has it (ADR-134). Each message goes on a connection of its own, one after the
 * other, away from the conversation, which goes on taking results meanwhile. The analyzer's answer
 * is kept as anything else it sends, and says how many tests it refused.
 */
internal class OrderLine(
    private val analyzer: String,
    address: InetSocketAddress,
    private val keeper: MessageKeeper,
    private val clock: Clock,
    private val answerWithin: Duration = ANSWER_WITHIN,
) {
    private val transport = Dialling(address)
    private val sending: ExecutorService = Executors.newSingleThreadExecutor(Thread.ofVirtual().name("orders-", 0).factory())

    /** Sends [orders], an HL7 message, once those before it have gone. */
    fun send(orders: String) {
        sending.execute {
            try {
                deliver(orders)
            } catch (exception: IOException) {
                log.warn("Couldn't tell analyzer {} its tests: {}", analyzer, exception.message)
            }
        }
    }

    /** Takes no more; what was given is still sent. */
    fun finish() = sending.shutdown()

    private fun deliver(orders: String) {
        transport.open { true }.use { connection ->
            connection.write(Mllp.frame(orders))
            val received = answer(connection)
            if (received == null) {
                log.warn("Analyzer {} was told its tests, and didn't answer", analyzer)
                return
            }
            val problem = problem(received)
            keeper.keep(received, emptyList(), emptyList(), listOfNotNull(problem))
            if (problem == null) log.info("Analyzer {} took its tests", analyzer) else log.warn("Analyzer {}: {}", analyzer, problem)
        }
    }

    /** What the analyzer answers; null when nothing whole comes in time, or it closes the connection. */
    private fun answer(connection: Connection): Received? {
        val receiver = MllpReceiver()
        val until = System.nanoTime() + answerWithin.toNanos()
        try {
            while (System.nanoTime() < until) {
                val byte = connection.read(Conversation.POLL) ?: continue
                receiver.accept(byte, clock.instant())?.takeIf { it.complete }?.let { return it }
            }
        } catch (_: EOFException) {
            log.info("Analyzer {} closed the connection for its tests", analyzer)
        }
        return null
    }

    private fun problem(received: Received): String? {
        val answer = runCatching { OrdersAnswer.of(Hl7Message.parse(received.text)) }.getOrNull()
        return when {
            answer == null -> "The analyzer's answer to its tests couldn't be read"
            !answer.taken -> "The analyzer refused the tests it was told"
            answer.refused > 0 -> "The analyzer refused ${answer.refused} of the tests it was told"
            else -> null
        }
    }

    private companion object {
        val ANSWER_WITHIN: Duration = Duration.ofSeconds(30)
        val log = LoggerFactory.getLogger(OrderLine::class.java)
    }
}

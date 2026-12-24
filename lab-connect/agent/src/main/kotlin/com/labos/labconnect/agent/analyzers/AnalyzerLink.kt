package com.labos.labconnect.agent.analyzers

import com.labos.astm.Line
import com.labos.connect.protocol.AnalyzerSetup
import org.slf4j.LoggerFactory
import java.io.IOException
import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * The agent's link to one analyzer (ADR-043), on a thread of its own: it opens the analyzer's
 * [transport], talks to it through [conversation], and opens it again after [retry] whenever the
 * connection ends, until [close].
 */
internal class AnalyzerLink(
    val setup: AnalyzerSetup,
    private val conversation: (Line) -> Conversation,
    private val retry: Duration = RETRY,
    private val transport: Transport = Transport.of(setup),
) {
    private val closed = CountDownLatch(1)
    private val thread = Thread.ofPlatform().name("analyzer-${setup.id}").daemon().unstarted(::run)

    @Volatile
    private var connection: Connection? = null

    private val running: Boolean get() = closed.count > 0

    fun start() = thread.start()

    /** Ends the link, and the connection it has. */
    fun close() {
        closed.countDown()
        connection?.close()
        transport.close()
        thread.join(STOP_WITHIN.toMillis())
    }

    private fun run() {
        log.info("Linking to analyzer {} ({})", setup.name, setup.link)
        while (running) {
            try {
                transport.open { running }.use { connection ->
                    this.connection = connection
                    log.info("Analyzer {} connected from {}", setup.name, connection.peer)
                    conversation(connection).run { running }
                }
            } catch (exception: IOException) {
                if (running) log.warn("Analyzer {} link failed: {}; trying again in {} s", setup.name, exception.message, retry.toSeconds())
            } finally {
                connection = null
            }
            closed.await(retry.toMillis(), TimeUnit.MILLISECONDS)
        }
        transport.close()
    }

    private companion object {
        val RETRY: Duration = Duration.ofSeconds(5)
        val STOP_WITHIN: Duration = Duration.ofSeconds(5)
        val log = LoggerFactory.getLogger(AnalyzerLink::class.java)
    }
}

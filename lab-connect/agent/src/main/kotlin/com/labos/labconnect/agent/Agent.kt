package com.labos.labconnect.agent

import com.labos.connect.protocol.Channel
import com.labos.labconnect.agent.analyzers.AnalyzerHub
import org.slf4j.LoggerFactory
import java.net.http.HttpClient
import java.net.http.WebSocketHandshakeException
import java.time.Clock
import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.random.RandomGenerator

/**
 * Keeps the channel open (guide §11.2, ADR-042): it connects with the device's certificate,
 * reconnects with backoff when the connection drops, and connects again at once with a renewed
 * certificate. When the cloud says trying again soon won't help, because the device is revoked,
 * replaced or speaks no version the cloud does, it waits long between tries. Its analyzers
 * (ADR-043) keep running throughout, whether or not the channel is open.
 */
internal class Agent(
    private val home: AgentHome,
    private val printers: PrinterPort,
    private val clock: Clock,
    private val version: String,
    private val backoff: Backoff = Backoff(),
) {
    private val stopped = CountDownLatch(1)

    @Volatile
    private var current: Connection? = null

    /** Runs until [stop]. */
    fun run() {
        val handled = HandledJobs(home.handledJobsFile, clock)
        AnalyzerHub(home.analyzerFiles, clock).use { analyzers ->
            analyzers.journal.listener = { current?.journaled() }
            analyzers.start()
            while (stopped.count > 0) {
                val ending = connectOnce(handled, analyzers)
                val wait = backoff.after(ending)
                describe(ending, wait)
                if (stopped.await(wait.toMillis(), TimeUnit.MILLISECONDS)) break
            }
        }
    }

    fun stop() {
        stopped.countDown()
        current?.close()
    }

    private fun connectOnce(
        handled: HandledJobs,
        analyzers: AnalyzerHub,
    ): Ending {
        val settings = home.settings()
        val credentials = home.credentials()
        val http = HttpClient.newBuilder().sslContext(credentials.sslContext()).connectTimeout(CONNECT_TIMEOUT).build()
        return http.use {
            val connection =
                Connection({ outbox -> AgentSession(outbox, home, credentials, printers, handled, analyzers, clock, version) }, clock)
            try {
                val socket =
                    http
                        .newWebSocketBuilder()
                        .connectTimeout(CONNECT_TIMEOUT)
                        .buildAsync(settings.channelUrl, connection)
                        .get(CONNECT_TIMEOUT.toSeconds() * 2, TimeUnit.SECONDS)
                current = connection
                connection.opened(socket, HELLO_WITHIN)
                if (stopped.count == 0L) connection.close()
                connection.ended.get()
            } catch (exception: ExecutionException) {
                when (val cause = exception.cause) {
                    is WebSocketHandshakeException -> Ending.Refused(cause.response.statusCode())
                    else -> Ending.Failed(cause ?: exception, welcomed = false)
                }
            } catch (exception: TimeoutException) {
                Ending.Failed(exception, welcomed = false)
            } finally {
                current = null
            }
        }
    }

    private fun describe(
        ending: Ending,
        wait: Duration,
    ) {
        when (ending) {
            Ending.Renewed -> {
                log.info("Reconnecting with the renewed certificate")
            }

            is Ending.Closed -> {
                log.info("The channel closed ({} {}); reconnecting in {} s", ending.code, ending.reason, wait.toSeconds())
            }

            is Ending.Refused -> {
                log.warn("The cloud refused this device ({}); trying again in {} min", ending.status, wait.toMinutes())
            }

            is Ending.Failed -> {
                log.warn(
                    "Couldn't keep the channel open: {}; reconnecting in {} s",
                    ending.cause.toString(),
                    wait.toSeconds(),
                )
            }
        }
    }

    private companion object {
        val CONNECT_TIMEOUT: Duration = Duration.ofSeconds(30)
        val HELLO_WITHIN: Duration = Duration.ofSeconds(30)
        val log = LoggerFactory.getLogger(Agent::class.java)
    }
}

/**
 * How long the agent waits before connecting again: doubling from a second to a minute while
 * connections keep failing, with jitter so a lab's agents don't all reconnect at once after an
 * outage; at once with a renewed certificate; and a quarter of an hour when the cloud has said
 * no to this device.
 */
internal class Backoff(
    private val random: RandomGenerator = RandomGenerator.getDefault(),
) {
    private var failures = 0

    fun after(ending: Ending): Duration {
        if (ending == Ending.Renewed) {
            failures = 0
            return Duration.ZERO
        }
        if (final(ending)) return FINAL
        if (ending.welcomed) failures = 0
        val ceiling = FIRST.multipliedBy(1L shl minOf(failures, MAX_DOUBLINGS)).coerceAtMost(LONGEST)
        failures++
        return Duration.ofMillis(ceiling.toMillis() / 2 + random.nextLong(ceiling.toMillis() / 2 + 1))
    }

    private fun final(ending: Ending): Boolean =
        when (ending) {
            is Ending.Closed -> ending.code in Channel.FINAL_CLOSE_CODES
            is Ending.Refused -> ending.status in REFUSED
            else -> false
        }

    companion object {
        val FIRST: Duration = Duration.ofSeconds(1)
        val LONGEST: Duration = Duration.ofMinutes(1)
        val FINAL: Duration = Duration.ofMinutes(15)
        private const val MAX_DOUBLINGS = 6

        /** What the cloud answers a certificate it doesn't accept with; anything else may pass. */
        private val REFUSED = setOf(401, 403)
    }
}

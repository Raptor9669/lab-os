package com.labos.labconnect.agent

import com.labos.connect.protocol.Channel
import com.labos.connect.protocol.Message
import com.labos.connect.protocol.Payload
import com.labos.connect.protocol.ProtocolCodec
import com.labos.connect.protocol.ProtocolViolation
import org.slf4j.LoggerFactory
import java.net.http.WebSocket
import java.time.Clock
import java.time.Duration
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionStage
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/** How a connection ended, which decides how soon the next one is tried. */
internal sealed interface Ending {
    /** The cloud welcomed the agent before it ended. */
    val welcomed: Boolean

    /** Closed with [code]; one of [Channel.FINAL_CLOSE_CODES] means trying again soon won't help. */
    data class Closed(
        val code: Int,
        val reason: String,
        override val welcomed: Boolean,
    ) : Ending

    /** The cloud answered the handshake with [status]: 403 for a certificate it doesn't accept. */
    data class Refused(
        val status: Int,
    ) : Ending {
        override val welcomed = false
    }

    /** The network or TLS failed, or the cloud didn't answer in time. */
    data class Failed(
        val cause: Throwable,
        override val welcomed: Boolean,
    ) : Ending

    /** The device has a new certificate, to connect with now. */
    data object Renewed : Ending {
        override val welcomed = true
    }
}

/**
 * One open channel (guide §11.2): messages in and out, and heartbeats once the cloud welcomes the
 * agent. Messages are handled one at a time, off the socket's thread, so a slow printer never
 * holds up the socket; sends go one at a time too, as the JDK's WebSocket requires.
 */
internal class Connection(
    session: (Outbox) -> AgentSession,
    private val clock: Clock,
) : WebSocket.Listener,
    Outbox {
    private val codec = ProtocolCodec()
    private val worker = Executors.newSingleThreadExecutor(Thread.ofPlatform().name("lab-connect-messages").daemon().factory())
    private val timer = Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().name("lab-connect-heartbeat").daemon().factory())
    private val text = StringBuilder()
    private val session = session(this)

    @Volatile
    private var socket: WebSocket? = null

    @Volatile
    private var welcomed = false

    /** Completes when the connection ends. */
    val ended = CompletableFuture<Ending>()

    /** The socket is open: says hello, and gives the cloud [helloWithin] to welcome the agent. */
    fun opened(
        socket: WebSocket,
        helloWithin: Duration,
    ) {
        this.socket = socket
        submit(session::opened)
        val noWelcome = { if (!welcomed) end(Ending.Failed(TimeoutException("No welcome within $helloWithin"), false)) }
        timer.schedule(noWelcome, helloWithin.toMillis(), TimeUnit.MILLISECONDS)
    }

    override fun onText(
        webSocket: WebSocket,
        data: CharSequence,
        last: Boolean,
    ): CompletionStage<*>? {
        text.append(data)
        if (text.length > Channel.MAX_MESSAGE_BYTES) {
            end(Ending.Failed(ProtocolViolation("A message over ${Channel.MAX_MESSAGE_BYTES} bytes"), welcomed))
        } else if (last) {
            val message = text.toString()
            text.setLength(0)
            submit { handle(message) }
        }
        webSocket.request(1)
        return null
    }

    override fun onClose(
        webSocket: WebSocket,
        statusCode: Int,
        reason: String,
    ): CompletionStage<*>? {
        end(Ending.Closed(statusCode, reason, welcomed))
        return null
    }

    override fun onError(
        webSocket: WebSocket,
        error: Throwable,
    ) {
        end(Ending.Failed(error, welcomed))
    }

    override fun send(
        payload: Payload,
        id: UUID,
    ) {
        val open = socket ?: return
        val text = codec.encode(Message(id, session.version, clock.instant(), payload))
        synchronized(this) {
            try {
                open.sendText(text, true).get(SEND_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            } catch (exception: ExecutionException) {
                end(Ending.Failed(exception.cause ?: exception, welcomed))
            } catch (exception: TimeoutException) {
                end(Ending.Failed(exception, welcomed))
            }
        }
    }

    override fun welcomed(heartbeat: Duration) {
        welcomed = true
        timer.scheduleAtFixedRate({ submit(session::beat) }, heartbeat.toMillis(), heartbeat.toMillis(), TimeUnit.MILLISECONDS)
    }

    override fun renewed() {
        socket?.sendClose(WebSocket.NORMAL_CLOSURE, "Renewed")
        end(Ending.Renewed)
    }

    /** An analyzer message was kept: it goes to the cloud now, if the cloud has welcomed the agent. */
    fun journaled() = submit(session::sendJournal)

    /** Closes the channel, as when the agent stops. */
    fun close() {
        socket?.sendClose(WebSocket.NORMAL_CLOSURE, "The agent is stopping")
        end(Ending.Closed(WebSocket.NORMAL_CLOSURE, "Stopped", welcomed))
    }

    private fun handle(message: String) {
        try {
            session.received(codec.decode(message))
        } catch (violation: ProtocolViolation) {
            log.warn("The cloud sent a message the agent can't read: {}", violation.message)
            socket?.sendClose(Channel.CLOSE_PROTOCOL_VIOLATION, "Protocol violation")
            end(Ending.Failed(violation, welcomed))
        }
    }

    /** Runs [task] on the message thread, unless the connection has ended. */
    private fun submit(task: () -> Unit) {
        if (ended.isDone) return
        try {
            worker.execute(task)
        } catch (_: RejectedExecutionException) {
            // The connection ended meanwhile; the next one starts afresh.
        }
    }

    private fun end(ending: Ending) {
        if (!ended.complete(ending)) return
        timer.shutdownNow()
        worker.shutdown()
        if (ending !is Ending.Closed && ending !is Ending.Renewed) socket?.abort()
    }

    private companion object {
        const val SEND_TIMEOUT_SECONDS = 10L
        val log = LoggerFactory.getLogger(Connection::class.java)
    }
}

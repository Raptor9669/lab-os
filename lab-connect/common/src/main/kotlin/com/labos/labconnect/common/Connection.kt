package com.labos.labconnect.common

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

/**
 * One open channel (guide §11.2): messages in and out, and heartbeats once the cloud welcomes the
 * device. Messages are handled one at a time, off the socket's thread, so slow work such as a
 * printer never holds up the socket; sends go one at a time too, as the JDK's WebSocket requires.
 */
class Connection<S : ChannelSession>(
    session: (Outbox) -> S,
    private val clock: Clock,
) : WebSocket.Listener,
    Outbox {
    private val codec = ProtocolCodec()
    private val worker = Executors.newSingleThreadExecutor(Thread.ofPlatform().name("lab-connect-messages").daemon().factory())
    private val timer = Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().name("lab-connect-heartbeat").daemon().factory())
    private val text = StringBuilder()
    private val session: S = session(this)

    @Volatile
    private var socket: WebSocket? = null

    @Volatile
    private var welcomed = false

    /** Completes when the connection ends. */
    val ended = CompletableFuture<Ending>()

    /** The socket is open: says hello, and gives the cloud [helloWithin] to welcome the device. */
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

    /** Runs [task] with the session on the message thread, unless the connection has ended. */
    fun later(task: (S) -> Unit) = submit { task(session) }

    /** Closes the channel, as when the device stops. */
    fun close() {
        socket?.sendClose(WebSocket.NORMAL_CLOSURE, "Stopping")
        end(Ending.Closed(WebSocket.NORMAL_CLOSURE, "Stopped", welcomed))
    }

    private fun handle(message: String) {
        try {
            session.received(codec.decode(message))
        } catch (violation: ProtocolViolation) {
            log.warn("The cloud sent a message this device can't read: {}", violation.message)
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

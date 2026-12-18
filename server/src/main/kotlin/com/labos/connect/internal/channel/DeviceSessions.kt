package com.labos.connect.internal.channel

import com.labos.connect.internal.ConnectProperties
import com.labos.connect.internal.app.ChannelService
import com.labos.connect.internal.app.ConnectedDevice
import com.labos.connect.internal.app.DeviceChannels
import com.labos.connect.internal.domain.DueJob
import com.labos.connect.internal.domain.PrinterConnection
import com.labos.connect.protocol.Ack
import com.labos.connect.protocol.Channel
import com.labos.connect.protocol.Message
import com.labos.connect.protocol.Payload
import com.labos.connect.protocol.Print
import com.labos.connect.protocol.PrintDocument
import com.labos.connect.protocol.PrinterAddress
import com.labos.connect.protocol.ProtocolCodec
import com.labos.platform.DeviceId
import com.labos.platform.Ids
import org.slf4j.LoggerFactory
import org.slf4j.MDC
import org.springframework.beans.factory.DisposableBean
import org.springframework.context.SmartLifecycle
import org.springframework.web.socket.CloseStatus
import org.springframework.web.socket.TextMessage
import org.springframework.web.socket.WebSocketSession
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator
import java.io.IOException
import java.time.Clock
import java.time.Instant
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock

/** One device's open channel on this server. */
internal class LiveSession(
    session: WebSocketSession,
    val device: ConnectedDevice,
    val openedAt: Instant,
) {
    private val session = ConcurrentWebSocketSessionDecorator(session, SEND_TIME_LIMIT_MS, Channel.MAX_MESSAGE_BYTES)
    val id: String = session.id

    /** The protocol version agreed at hello; null until then. */
    @Volatile
    var version: Int? = null

    /** Held while the device's jobs are being sent, so two senders never send the same jobs at once. */
    val delivering = ReentrantLock()

    val ready: Boolean get() = version != null

    val open: Boolean get() = session.isOpen

    fun send(text: String) = session.sendMessage(TextMessage(text))

    fun close(
        code: Int,
        reason: String,
    ) {
        try {
            session.close(CloseStatus(code, reason))
        } catch (exception: IOException) {
            log.debug("The channel of device {} was already gone", device.deviceId, exception)
        }
    }

    private companion object {
        const val SEND_TIME_LIMIT_MS = 10_000
        val log = LoggerFactory.getLogger(LiveSession::class.java)
    }
}

/**
 * Every device channel open on this server (ADR-042), and the sending of each device's print jobs
 * and queued messages (ADR-043): when the transaction that queued them commits, when the device
 * says hello, and on a sweep every few seconds that also resends what wasn't acknowledged and
 * closes channels that never said hello. A second channel from the same device replaces the first.
 *
 * Stopping closes every channel and pauses the sweep, and starting resumes it, as often as the
 * context asks; the threads end only when the context closes.
 */
internal class DeviceSessions(
    private val channel: ChannelService,
    private val properties: ConnectProperties,
    private val clock: Clock,
) : DeviceChannels,
    SmartLifecycle,
    DisposableBean {
    private val codec = ProtocolCodec()
    private val sessions = ConcurrentHashMap<DeviceId, LiveSession>()
    private val workers: ExecutorService = Executors.newVirtualThreadPerTaskExecutor()
    private val timer: ScheduledExecutorService =
        Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().daemon().name("connect-sweep").factory())

    @Volatile
    private var sweeping: ScheduledFuture<*>? = null

    fun opened(
        session: WebSocketSession,
        device: ConnectedDevice,
    ): LiveSession {
        val live = LiveSession(session, device, clock.instant())
        sessions.put(device.deviceId, live)?.close(Channel.CLOSE_REPLACED, "Another connection of this device took over")
        return live
    }

    fun of(session: WebSocketSession): LiveSession? =
        sessions[DeviceHandshake.deviceOf(session.attributes).deviceId]?.takeIf { it.id == session.id }

    fun closed(session: WebSocketSession) {
        val device = DeviceHandshake.deviceOf(session.attributes).deviceId
        sessions.computeIfPresent(device) { _, live -> live.takeUnless { it.id == session.id } }
    }

    /** The device said hello in [version]: from now on it takes jobs. */
    fun ready(
        live: LiveSession,
        version: Int,
    ) {
        live.version = version
        workers.submit { deliver(live) }
    }

    /** Sends [payload] to the device in its protocol version, as a message of its own. */
    fun send(
        live: LiveSession,
        payload: Payload,
        id: UUID = Ids.new(),
        version: Int = checkNotNull(live.version),
    ) {
        live.send(codec.encode(Message(id, version, clock.instant(), payload)))
    }

    /**
     * Works out the acknowledgement [work] gives on a thread of its own, and sends it if the channel
     * is still open: for messages that take a while, so the device's heartbeats keep coming meanwhile.
     */
    fun inBackground(
        live: LiveSession,
        work: () -> Ack,
    ) {
        workers.submit {
            MDC.putCloseable(MDC_DEVICE, live.device.deviceId.toString()).use {
                try {
                    val ack = work()
                    if (live.open) send(live, ack)
                } catch (exception: IOException) {
                    log.info("Couldn't acknowledge device {}'s message; it will send it again", live.device.deviceId, exception)
                } catch (exception: IllegalStateException) {
                    log.info("Device {}'s channel closed before its message was acknowledged", live.device.deviceId, exception)
                } catch (exception: RuntimeException) {
                    log.error("Device {}'s message failed; it will send it again", live.device.deviceId, exception)
                }
            }
        }
    }

    override fun wake(device: DeviceId) {
        sessions[device]?.takeIf { it.ready }?.let { live -> workers.submit { deliver(live) } }
    }

    override fun disconnect(
        device: DeviceId,
        code: Int,
        reason: String,
    ) {
        sessions.remove(device)?.close(code, reason)
    }

    private fun sweep() {
        val helloBy = clock.instant() - properties.channel.helloWithin
        sessions.values.forEach { live ->
            when {
                live.ready -> workers.submit { deliver(live) }
                live.openedAt < helloBy -> live.close(Channel.CLOSE_PROTOCOL_VIOLATION, "No hello")
            }
        }
    }

    /** What [job] sends its device: a label printer's commands, or a report printer's document (ADR-082). */
    private fun payloadOf(job: DueJob): Payload =
        when (val connection = job.connection) {
            is PrinterConnection.Network -> Print.of(PrinterAddress(connection.host, connection.port), job.data)
            is PrinterConnection.Queue -> PrintDocument.of(connection.name, connection.tray, job.copies, job.data)
        }

    private fun deliver(live: LiveSession) {
        if (!live.open || !live.delivering.tryLock()) return
        MDC.putCloseable(MDC_DEVICE, live.device.deviceId.toString()).use {
            try {
                val jobs = channel.dueJobs(live.device)
                jobs.forEach { job -> send(live, payloadOf(job), job.id.value) }
                channel.sent(live.device, jobs.map { it.id })
                val messages = channel.dueMessages(live.device)
                messages.forEach { message -> send(live, message.payload, message.id) }
                channel.messagesSent(live.device, messages.map { it.id })
            } catch (exception: IOException) {
                log.info("Couldn't send device {} its jobs; they wait for its next connection", live.device.deviceId, exception)
                live.close(CloseStatus.SESSION_NOT_RELIABLE.code, "Send failed")
            } catch (exception: IllegalStateException) {
                log.info("Device {}'s channel closed while its jobs were sent", live.device.deviceId, exception)
            } finally {
                live.delivering.unlock()
            }
        }
    }

    @Synchronized
    override fun start() {
        if (sweeping != null) return
        val every = properties.printJobs.sweepInterval.toMillis()
        sweeping = timer.scheduleWithFixedDelay(::sweepSafely, every, every, TimeUnit.MILLISECONDS)
    }

    @Synchronized
    override fun stop() {
        sweeping?.cancel(false)
        sweeping = null
        sessions.values.forEach { it.close(CloseStatus.GOING_AWAY.code, "The server is stopping") }
        sessions.clear()
    }

    override fun isRunning(): Boolean = sweeping != null

    override fun destroy() {
        stop()
        timer.shutdownNow()
        workers.shutdown()
    }

    private fun sweepSafely() {
        try {
            sweep()
        } catch (exception: RuntimeException) {
            log.error("The channel sweep failed; it runs again shortly", exception)
        }
    }

    private companion object {
        const val MDC_DEVICE = "deviceId"
        val log = LoggerFactory.getLogger(DeviceSessions::class.java)
    }
}

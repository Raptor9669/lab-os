package com.labos.labconnect.agent.analyzers

import com.labos.astm.Line
import com.labos.connect.protocol.AnalyzerSetup
import com.labos.connect.protocol.LinkMode
import org.slf4j.LoggerFactory
import java.io.BufferedInputStream
import java.io.EOFException
import java.io.IOException
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** A TCP connection to an analyzer, as a LIS01-A2 line. */
internal class SocketLine(
    private val socket: Socket,
) : Line {
    private val input = BufferedInputStream(socket.getInputStream())
    private val output: OutputStream = socket.getOutputStream()
    private var timeoutMillis = -1

    override fun read(timeout: Duration): Int? {
        val millis = timeout.toMillis().toInt().coerceAtLeast(1)
        if (millis != timeoutMillis) {
            socket.soTimeout = millis
            timeoutMillis = millis
        }
        return try {
            input.read().also { if (it < 0) throw EOFException("The analyzer closed the connection") }
        } catch (_: SocketTimeoutException) {
            null
        }
    }

    override fun write(bytes: ByteArray) {
        output.write(bytes)
        output.flush()
    }
}

/**
 * The agent's link to one analyzer (ADR-043), on a thread of its own: it connects to the analyzer,
 * or listens on the analyzer's port and accepts the analyzer's own address only, talks to it
 * through [conversation], and connects again after [retry] whenever the connection ends, until
 * [close]. The link is plain TCP, as analyzers speak it, on the lab's own network.
 */
internal class AnalyzerLink(
    val setup: AnalyzerSetup,
    private val conversation: (Line) -> Conversation,
    private val retry: Duration = RETRY,
) {
    private val closed = CountDownLatch(1)
    private val thread = Thread.ofPlatform().name("analyzer-${setup.id}").daemon().unstarted(::run)

    @Volatile
    private var socket: Socket? = null

    @Volatile
    private var server: ServerSocket? = null

    private val running: Boolean get() = closed.count > 0

    fun start() = thread.start()

    /** Ends the link, and the connection it has. */
    fun close() {
        closed.countDown()
        socket?.close()
        server?.close()
        thread.join(STOP_WITHIN.toMillis())
    }

    private fun run() {
        log.info("Linking to analyzer {} ({} {}:{})", setup.name, setup.link.mode, setup.link.host, setup.link.port)
        while (running) {
            try {
                open().use { socket ->
                    this.socket = socket
                    log.info("Analyzer {} connected from {}", setup.name, socket.remoteSocketAddress)
                    conversation(SocketLine(socket)).run { running }
                }
            } catch (exception: IOException) {
                if (running) log.warn("Analyzer {} link failed: {}; trying again in {} s", setup.name, exception.message, retry.toSeconds())
            } finally {
                socket = null
            }
            closed.await(retry.toMillis(), TimeUnit.MILLISECONDS)
        }
        server?.close()
    }

    private fun open(): Socket =
        when (setup.link.mode) {
            LinkMode.CONNECT -> {
                Socket().apply {
                    connect(InetSocketAddress(setup.link.host, setup.link.port), CONNECT_TIMEOUT.toMillis().toInt())
                }
            }

            LinkMode.LISTEN -> {
                accept()
            }
        }

    /** The next connection from the analyzer's own address; any other is closed at once. */
    private fun accept(): Socket {
        val listening = server ?: ServerSocket(setup.link.port).also { server = it }
        while (running) {
            val socket = listening.accept()
            val allowed = InetAddress.getAllByName(setup.link.host).toSet()
            if (socket.inetAddress in allowed) return socket
            log.warn(
                "Refused a connection from {} on analyzer {}'s port: only {} may connect",
                socket.inetAddress,
                setup.name,
                setup.link.host,
            )
            socket.close()
        }
        throw IOException("The link is closed")
    }

    private companion object {
        val RETRY: Duration = Duration.ofSeconds(5)
        val CONNECT_TIMEOUT: Duration = Duration.ofSeconds(10)
        val STOP_WITHIN: Duration = Duration.ofSeconds(5)
        val log = LoggerFactory.getLogger(AnalyzerLink::class.java)
    }
}

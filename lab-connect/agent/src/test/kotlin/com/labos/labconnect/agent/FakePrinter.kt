package com.labos.labconnect.agent

import com.labos.connect.protocol.PrinterAddress
import java.net.InetAddress
import java.net.ServerSocket
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

/** A label printer on 127.0.0.1 that keeps the bytes of each job it is sent, one connection a job. */
internal class FakePrinter : AutoCloseable {
    private val server = ServerSocket(0, BACKLOG, InetAddress.getLoopbackAddress())
    private val received = CopyOnWriteArrayList<ByteArray>()

    val address = PrinterAddress("127.0.0.1", server.localPort)

    /** What each job sent, in order. */
    val jobs: List<ByteArray> get() = received.toList()

    /** The first [count] jobs, once they have come; fails when they don't within a few seconds. */
    fun awaitJobs(count: Int): List<ByteArray> {
        val until = System.nanoTime() + WAIT.toNanos()
        while (received.size < count) {
            check(System.nanoTime() < until) { "The printer got ${received.size} of $count jobs" }
            Thread.sleep(POLL_MS)
        }
        return jobs
    }

    init {
        thread(isDaemon = true, name = "fake-printer") {
            while (!server.isClosed) {
                runCatching { server.accept() }.getOrNull()?.use { socket -> received.add(socket.getInputStream().readAllBytes()) }
            }
        }
    }

    override fun close() = server.close()

    private companion object {
        const val BACKLOG = 5
        const val POLL_MS = 20L
        val WAIT: Duration = Duration.ofSeconds(5)
    }
}

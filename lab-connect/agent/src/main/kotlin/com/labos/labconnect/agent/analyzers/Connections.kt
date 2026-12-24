package com.labos.labconnect.agent.analyzers

import com.fazecast.jSerialComm.SerialPort
import com.fazecast.jSerialComm.SerialPortInvalidPortException
import com.labos.astm.Line
import com.labos.connect.protocol.AnalyzerLink
import com.labos.connect.protocol.AnalyzerSetup
import com.labos.connect.protocol.FlowControl
import com.labos.connect.protocol.LinkMode
import com.labos.connect.protocol.Parity
import com.labos.connect.protocol.SerialSettings
import org.slf4j.LoggerFactory
import java.io.BufferedInputStream
import java.io.Closeable
import java.io.EOFException
import java.io.IOException
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.time.Duration

/** An open line to an analyzer, and who is at the other end of it. */
internal interface Connection :
    Line,
    Closeable {
    val peer: String
}

/** The way to an analyzer, which gives a new [Connection] whenever the last one ended. */
internal interface Transport : Closeable {
    /** Waits for the analyzer while [running]; throws [IOException] when it can't be reached. */
    fun open(running: () -> Boolean): Connection

    companion object {
        /** The transport [setup]'s link names. */
        fun of(setup: AnalyzerSetup): Transport {
            val link = setup.link
            return when (link.mode) {
                LinkMode.CONNECT -> Dialling(link.address())
                LinkMode.LISTEN -> Listening(setup.name, link.address())
                LinkMode.SERIAL -> SerialTransport(checkNotNull(link.serial) { "A serial link has its settings" })
            }
        }

        private fun AnalyzerLink.address(): InetSocketAddress =
            InetSocketAddress.createUnresolved(
                checkNotNull(host) { "A network link has a host" },
                checkNotNull(port) { "A network link has a port" },
            )
    }
}

/** A TCP connection to an analyzer. */
internal class SocketConnection(
    private val socket: Socket,
) : Connection {
    override val peer: String = socket.remoteSocketAddress.toString()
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

    override fun close() = socket.close()
}

/** The agent connects to the analyzer. */
internal class Dialling(
    private val address: InetSocketAddress,
) : Transport {
    override fun open(running: () -> Boolean): Connection {
        // Analyzers speak ASTM and HL7 over plain TCP on the lab's own network, with no TLS (ADR-043).
        // nosemgrep: kotlin.lang.security.unencrypted-socket.unencrypted-socket
        val socket = Socket()
        try {
            socket.connect(InetSocketAddress(address.hostString, address.port), CONNECT_TIMEOUT.toMillis().toInt())
        } catch (exception: IOException) {
            socket.close()
            throw exception
        }
        return SocketConnection(socket)
    }

    override fun close() = Unit

    private companion object {
        val CONNECT_TIMEOUT: Duration = Duration.ofSeconds(10)
    }
}

/** The analyzer connects to the agent's port, from its own address; any other is closed at once. */
private class Listening(
    private val analyzer: String,
    private val address: InetSocketAddress,
) : Transport {
    @Volatile
    private var server: ServerSocket? = null

    override fun open(running: () -> Boolean): Connection {
        // The analyzer dials in the same way, and only from its own address.
        // nosemgrep: kotlin.lang.security.unencrypted-socket.unencrypted-socket
        val listening = server ?: ServerSocket(address.port).also { server = it }
        while (running()) {
            val socket = listening.accept()
            val allowed = InetAddress.getAllByName(address.hostString).toSet()
            if (socket.inetAddress in allowed) return SocketConnection(socket)
            log.warn(
                "Refused a connection from {} on analyzer {}'s port: only {} may connect",
                socket.inetAddress,
                analyzer,
                address.hostString,
            )
            socket.close()
        }
        throw IOException("The link is closed")
    }

    override fun close() {
        server?.close()
    }

    private companion object {
        val log = LoggerFactory.getLogger(Listening::class.java)
    }
}

/** An analyzer on a serial port of the PC, or a USB adapter's (guide §11.5, ADR-124). */
private class SerialTransport(
    private val settings: SerialSettings,
) : Transport {
    override fun open(running: () -> Boolean): Connection {
        val port =
            try {
                SerialPort.getCommPort(settings.port)
            } catch (exception: SerialPortInvalidPortException) {
                throw IOException("The PC has no serial port ${settings.port}", exception)
            }
        port.setComPortParameters(settings.baudRate, settings.dataBits, stopBits(), parity())
        port.setFlowControl(flowControl())
        port.setComPortTimeouts(READ_AND_WRITE, SerialConnection.FIRST_TIMEOUT_MILLIS, WRITE_TIMEOUT_MILLIS)
        if (!port.openPort()) {
            throw IOException(
                "Serial port ${settings.port} couldn't be opened (error ${port.lastErrorCode}); another program may be using it",
            )
        }
        return SerialConnection(port)
    }

    override fun close() = Unit

    private fun stopBits(): Int = if (settings.stopBits == 2) SerialPort.TWO_STOP_BITS else SerialPort.ONE_STOP_BIT

    private fun parity(): Int =
        when (settings.parity) {
            Parity.NONE -> SerialPort.NO_PARITY
            Parity.ODD -> SerialPort.ODD_PARITY
            Parity.EVEN -> SerialPort.EVEN_PARITY
        }

    private fun flowControl(): Int =
        when (settings.flowControl) {
            FlowControl.NONE -> SerialPort.FLOW_CONTROL_DISABLED
            FlowControl.RTS_CTS -> SerialPort.FLOW_CONTROL_RTS_ENABLED or SerialPort.FLOW_CONTROL_CTS_ENABLED
            FlowControl.XON_XOFF -> SerialPort.FLOW_CONTROL_XONXOFF_IN_ENABLED or SerialPort.FLOW_CONTROL_XONXOFF_OUT_ENABLED
        }

    companion object {
        /** A read waits for its first byte at most; a write waits until its bytes have gone. */
        const val READ_AND_WRITE = SerialPort.TIMEOUT_READ_SEMI_BLOCKING or SerialPort.TIMEOUT_WRITE_BLOCKING
        private const val WRITE_TIMEOUT_MILLIS = 10_000
    }
}

/**
 * An open serial port. A serial line has no connection to close: when the analyzer is off, reads
 * time out, and only a port that has gone, such as an unplugged adapter's, ends it.
 */
private class SerialConnection(
    private val port: SerialPort,
) : Connection {
    override val peer: String = port.systemPortPath
    private val buffer = ByteArray(BUFFER)
    private var next = 0
    private var filled = 0
    private var timeoutMillis = FIRST_TIMEOUT_MILLIS

    override fun read(timeout: Duration): Int? {
        if (next == filled) {
            val millis = timeout.toMillis().toInt().coerceAtLeast(1)
            if (millis != timeoutMillis) {
                port.setComPortTimeouts(SerialTransport.READ_AND_WRITE, millis, port.writeTimeout)
                timeoutMillis = millis
            }
            next = 0
            filled = 0
            val count = port.readBytes(buffer, buffer.size)
            if (count < 0) throw IOException("Serial port $peer has gone")
            if (count == 0) return null
            filled = count
        }
        return buffer[next++].toInt() and BYTE
    }

    override fun write(bytes: ByteArray) {
        val written = port.writeBytes(bytes, bytes.size)
        if (written != bytes.size) throw IOException("Serial port $peer took $written of ${bytes.size} bytes")
    }

    override fun close() {
        port.closePort()
    }

    companion object {
        const val FIRST_TIMEOUT_MILLIS = 200
        private const val BUFFER = 1024
        private const val BYTE = 0xFF
    }
}

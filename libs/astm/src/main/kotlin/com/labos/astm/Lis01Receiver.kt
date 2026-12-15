package com.labos.astm

import java.io.ByteArrayOutputStream
import java.time.Duration
import java.time.Instant

/** Where LIS01-A2 bytes come from and go to: a TCP socket or a serial port. */
interface Line {
    /**
     * The next byte, 0 to 255, waiting at most [timeout]; null if none came in time. Throws
     * [java.io.EOFException] once the other end has closed the line.
     */
    fun read(timeout: Duration): Int?

    fun write(bytes: ByteArray)

    fun write(byte: Int) = write(byteArrayOf(byte.toByte()))
}

/**
 * A message as the instrument sent it: the [text] of its frames, records ended by CR, and the
 * [frames] themselves, as received. It is [complete] when the instrument ended it with EOT, and
 * [truncated] when it was longer than the receiver keeps.
 */
class Received(
    val text: String,
    val frames: ByteArray,
    val complete: Boolean,
    val truncated: Boolean,
)

/**
 * The receiving side of CLSI LIS01-A2, fed one byte at a time from the line. It answers ENQ with
 * ACK; checks each frame's checksum and number, and ACKs or NAKs it; ACKs a frame sent again
 * without keeping it twice; and gives the message back at EOT. After [timeout] without a byte it
 * gives up and returns to neutral, giving back what it had, so nothing received is lost.
 */
class Lis01Receiver(
    private val line: Line,
    private val maxBytes: Int = DEFAULT_MAX_BYTES,
    private val timeout: Duration = RECEIVE_TIMEOUT,
) {
    private var receiving = false
    private var inFrame = false
    private var expected = 1
    private var lastKept: Int? = null
    private var lastByteAt = Instant.MIN
    private val frame = ByteArrayOutputStream()
    private val text = StringBuilder()
    private val frames = ByteArrayOutputStream()
    private var truncated = false

    /** Whether the line is neutral, so the host may send. */
    val idle: Boolean get() = !receiving

    /** Takes [byte] from the line at [now]; returns the message once the instrument ends it. */
    fun accept(
        byte: Int,
        now: Instant,
    ): Received? {
        lastByteAt = now
        return when {
            // Anything but ENQ on a neutral line is noise.
            !receiving -> {
                if (byte == Ascii.ENQ) establish()
                null
            }

            inFrame -> {
                inFrame(byte)
                null
            }

            else -> {
                betweenFrames(byte)
            }
        }
    }

    /** Gives up the message once nothing has come for the timeout; returns what had come, if anything. */
    fun checkTimeout(now: Instant): Received? {
        if (!receiving || Duration.between(lastByteAt, now) < timeout) return null
        return finish(complete = false)
    }

    /** The line closed: gives back what had come of a message in progress, marked incomplete. */
    fun interrupt(): Received? = if (receiving) finish(complete = false) else null

    private fun inFrame(byte: Int) {
        frame.write(byte)
        when {
            byte == Ascii.LF -> frameEnded()
            frame.size() > MAX_FRAME_BYTES -> abandonFrame()
        }
    }

    private fun betweenFrames(byte: Int): Received? {
        when (byte) {
            Ascii.STX -> {
                frame.reset()
                frame.write(byte)
                inFrame = true
            }

            Ascii.EOT -> {
                return finish(complete = true)
            }

            // The instrument started over without ending: what it sent so far stands.
            Ascii.ENQ -> {
                line.write(Ascii.ACK)
            }
        }
        return null
    }

    private fun establish() {
        receiving = true
        inFrame = false
        expected = 1
        lastKept = null
        text.setLength(0)
        frames.reset()
        truncated = false
        line.write(Ascii.ACK)
    }

    private fun frameEnded() {
        inFrame = false
        val bytes = frame.toByteArray()
        val received =
            try {
                Frame.read(bytes)
            } catch (_: FrameError) {
                line.write(Ascii.NAK)
                return
            }
        when (received.number) {
            expected -> {
                keep(received, bytes)
                lastKept = expected
                expected = Frame.next(expected)
                line.write(Ascii.ACK)
            }

            // The frame just kept, sent again because its ACK was lost.
            lastKept -> {
                line.write(Ascii.ACK)
            }

            else -> {
                line.write(Ascii.NAK)
            }
        }
    }

    private fun keep(
        received: Frame,
        bytes: ByteArray,
    ) {
        if (frames.size() + bytes.size > maxBytes) {
            truncated = true
            return
        }
        frames.write(bytes)
        text.append(received.text)
        // A record ends with CR; some instruments leave it out of a record's last frame.
        if (received.last && !received.text.endsWith('\r')) text.append('\r')
    }

    private fun abandonFrame() {
        inFrame = false
        line.write(Ascii.NAK)
    }

    private fun finish(complete: Boolean): Received? {
        receiving = false
        inFrame = false
        if (frames.size() == 0 && !truncated) return null
        return Received(text.toString(), frames.toByteArray(), complete, truncated)
    }

    companion object {
        /** How long a receiver waits for the next byte before it gives the message up (LIS01-A2). */
        val RECEIVE_TIMEOUT: Duration = Duration.ofSeconds(30)

        /** The most of one message kept; a larger one is kept up to this, marked truncated. */
        const val DEFAULT_MAX_BYTES = 512 * 1024

        /** A frame's longest: STX, number, 240 characters, end, checksum, CR LF, with room for a lax instrument. */
        private const val MAX_FRAME_BYTES = 1024
    }
}

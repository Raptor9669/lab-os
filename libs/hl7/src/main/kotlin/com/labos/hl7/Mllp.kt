package com.labos.hl7

import com.labos.astm.Ascii
import com.labos.astm.Received
import java.io.ByteArrayOutputStream
import java.time.Duration
import java.time.Instant

/** The Minimal Lower Layer Protocol, which frames an HL7 v2 message: VT, the message, then FS and CR. */
object Mllp {
    /** [message], framed to send. */
    fun frame(message: String): ByteArray =
        byteArrayOf(Ascii.VT.toByte()) + message.toByteArray(Charsets.ISO_8859_1) + byteArrayOf(Ascii.FS.toByte(), Ascii.CR.toByte())
}

/**
 * The receiving side of MLLP, fed one byte at a time from the line. It gives a message back once FS
 * ends it. MLLP has no checksum, so one cut short, by a new message, by [timeout] without a byte or
 * by the line closing, is given back marked incomplete: its last value may have lost its end.
 */
class MllpReceiver(
    private val maxBytes: Int = DEFAULT_MAX_BYTES,
    private val timeout: Duration = RECEIVE_TIMEOUT,
) {
    private var receiving = false
    private var truncated = false
    private var lastByteAt = Instant.MIN
    private val bytes = ByteArrayOutputStream()

    /** Takes [byte] from the line at [now]; returns the message it ends, or the one it cuts short. */
    fun accept(
        byte: Int,
        now: Instant,
    ): Received? {
        lastByteAt = now
        return when {
            byte == Ascii.VT -> interrupt().also { start() }

            // Between messages there is only the CR after FS, and noise.
            !receiving -> null

            byte == Ascii.FS -> finish(complete = true)

            else -> null.also { keep(byte) }
        }
    }

    /** Gives up the message once nothing has come for the timeout; returns what had come. */
    fun checkTimeout(now: Instant): Received? = if (receiving && Duration.between(lastByteAt, now) >= timeout) interrupt() else null

    /** The message in progress was cut short: gives back what had come of it, marked incomplete. */
    fun interrupt(): Received? = if (receiving) finish(complete = false) else null

    private fun keep(byte: Int) {
        if (bytes.size() < maxBytes) bytes.write(byte) else truncated = true
    }

    private fun start() {
        receiving = true
        truncated = false
        bytes.reset()
        bytes.write(Ascii.VT)
    }

    private fun finish(complete: Boolean): Received? {
        receiving = false
        val text = bytes.toString(Charsets.ISO_8859_1).drop(1)
        if (text.isEmpty()) return null
        if (complete) bytes.write(Ascii.FS)
        return Received(text, bytes.toByteArray(), complete, truncated)
    }

    companion object {
        /** How long a message may pause before it is given up. */
        val RECEIVE_TIMEOUT: Duration = Duration.ofSeconds(30)

        /** The most of one message kept; a larger one is kept up to this, marked truncated. */
        const val DEFAULT_MAX_BYTES = 512 * 1024
    }
}

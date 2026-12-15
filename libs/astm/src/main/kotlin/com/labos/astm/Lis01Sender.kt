package com.labos.astm

import java.time.Duration

/** How sending a message went. */
sealed interface SendOutcome {
    /** The instrument took every frame. */
    data object Sent : SendOutcome

    /** The instrument sent ENQ as the host did: the host yields, and the caller receives first. */
    data object Contended : SendOutcome

    /** The instrument answered ENQ with NAK: it is busy, and the host tries again later. */
    data object Busy : SendOutcome

    /** The instrument stopped answering, or refused a frame too often; the host ended with EOT. */
    data class Failed(
        val reason: String,
    ) : SendOutcome
}

/**
 * The sending side of CLSI LIS01-A2, for the host: ENQ, then each frame until it is ACKed, at most
 * [MAX_TRIES] times, then EOT. It waits [replyTimeout] for each reply. A receiver's EOT in place of
 * an ACK asks the sender to stop soon; the host's messages are short, so it finishes the message.
 */
class Lis01Sender(
    private val line: Line,
    private val replyTimeout: Duration = REPLY_TIMEOUT,
    private val nanoTime: () -> Long = System::nanoTime,
) {
    /** Sends [records], each a record's text without its CR. */
    fun send(records: List<String>): SendOutcome {
        line.write(Ascii.ENQ)
        val reply = reply(Ascii.ENQ)
        return when (reply) {
            Ascii.ACK -> sendFrames(Frame.of(records))
            Ascii.ENQ -> SendOutcome.Contended
            Ascii.NAK -> SendOutcome.Busy
            else -> abort("No reply to ENQ${reply?.let { " but 0x%02X".format(it) }.orEmpty()}")
        }
    }

    private fun sendFrames(frames: List<Frame>): SendOutcome {
        val failure = frames.firstNotNullOfOrNull(::sendFrame)
        if (failure == null) line.write(Ascii.EOT)
        return failure ?: SendOutcome.Sent
    }

    /** Sends [frame] until it is taken; null once it is, the outcome when it never is. */
    private fun sendFrame(frame: Frame): SendOutcome? {
        val bytes = frame.bytes()
        repeat(MAX_TRIES) {
            line.write(bytes)
            when (reply(Ascii.STX)) {
                Ascii.ACK, Ascii.EOT -> return null
                Ascii.NAK -> Unit
                else -> return abort("No reply to frame ${frame.number}")
            }
        }
        return abort("Frame ${frame.number} was refused $MAX_TRIES times")
    }

    /** The instrument's reply to what started with [sent], skipping noise; null if none came in time. */
    private fun reply(sent: Int): Int? {
        val deadline = nanoTime() + replyTimeout.toNanos()
        while (true) {
            val left = deadline - nanoTime()
            if (left <= 0) return null
            val byte = line.read(Duration.ofNanos(left)) ?: return null
            val reply = byte == Ascii.ACK || byte == Ascii.NAK || byte == Ascii.EOT
            if (reply || (sent == Ascii.ENQ && byte == Ascii.ENQ)) return byte
        }
    }

    private fun abort(reason: String): SendOutcome {
        line.write(Ascii.EOT)
        return SendOutcome.Failed(reason)
    }

    companion object {
        /** How long a sender waits for each reply (LIS01-A2). */
        val REPLY_TIMEOUT: Duration = Duration.ofSeconds(15)

        /** How long the host waits after the instrument answers ENQ with NAK (LIS01-A2). */
        val BUSY_WAIT: Duration = Duration.ofSeconds(10)

        /** How often a frame is sent before the sender gives up (LIS01-A2). */
        const val MAX_TRIES = 6
    }
}

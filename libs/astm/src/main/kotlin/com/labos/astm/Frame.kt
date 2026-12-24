package com.labos.astm

import java.io.ByteArrayOutputStream

/** The control characters of CLSI LIS01-A2, and the two HL7 v2 frames a message with. */
object Ascii {
    const val STX = 0x02
    const val ETX = 0x03
    const val EOT = 0x04
    const val ENQ = 0x05
    const val ACK = 0x06
    const val LF = 0x0A
    const val VT = 0x0B
    const val CR = 0x0D
    const val NAK = 0x15
    const val ETB = 0x17
    const val FS = 0x1C
}

/** A frame that isn't one: no STX or end, a frame number that isn't a digit, or a wrong checksum. */
class FrameError(
    message: String,
) : RuntimeException(message)

/**
 * One frame of CLSI LIS01-A2: its [number] from 0 to 7, its [text], and whether it is the [last]
 * frame of a record (ETX) or one of its intermediate frames (ETB). On the line it is STX, the
 * number, the text, ETX or ETB, a two-digit hexadecimal checksum and CR LF.
 *
 * Bytes and characters map one to one (ISO 8859-1), so a frame's text keeps every byte it came
 * with. Frames written here carry at most [MAX_TEXT] characters; a longer one received is read,
 * since refusing it would lose its record.
 */
data class Frame(
    val number: Int,
    val text: String,
    val last: Boolean,
) {
    init {
        require(number in 0..MAX_NUMBER) { "A frame number is 0 to 7" }
    }

    /** The frame as it goes on the line. */
    fun bytes(): ByteArray {
        val body = ByteArrayOutputStream()
        body.write('0'.code + number)
        body.write(text.toByteArray(Charsets.ISO_8859_1))
        body.write(if (last) Ascii.ETX else Ascii.ETB)
        val checked = body.toByteArray()
        return ByteArrayOutputStream()
            .apply {
                write(Ascii.STX)
                write(checked)
                write(checksum(checked).toByteArray(Charsets.ISO_8859_1))
                write(Ascii.CR)
                write(Ascii.LF)
            }.toByteArray()
    }

    companion object {
        const val MAX_TEXT = 240
        private const val MAX_NUMBER = 7
        private const val FRAMES_PER_CYCLE = 8
        private const val CHECKSUM_MODULUS = 256
        private const val TRAILER = 4
        private const val BYTE_MASK = 0xFF

        /** STX, the number, ETX or ETB, the checksum and CR LF. */
        private const val MIN_SIZE = 7

        /** The frame number after [number]: 1 to 7, then 0. */
        fun next(number: Int): Int = (number + 1) % FRAMES_PER_CYCLE

        /** The two hexadecimal digits of the sum of [bytes], modulo 256. */
        fun checksum(bytes: ByteArray): String = "%02X".format(bytes.sumOf { it.toInt() and BYTE_MASK } % CHECKSUM_MODULUS)

        /**
         * The frames for [records], each a record's text without its CR: a record ends with CR
         * in its last frame, and one longer than a frame goes in intermediate frames first. Frames
         * are numbered on from [first].
         */
        fun of(
            records: List<String>,
            first: Int = 1,
        ): List<Frame> {
            var number = first
            return records.flatMap { record ->
                val chunks = "$record\r".chunked(MAX_TEXT)
                chunks.mapIndexed { index, chunk ->
                    Frame(number, chunk, last = index == chunks.lastIndex).also { number = next(number) }
                }
            }
        }

        /** Reads [bytes], from STX to LF. Throws [FrameError] for anything else, or a wrong checksum. */
        fun read(bytes: ByteArray): Frame {
            problem(bytes)?.let { throw FrameError(it) }
            val checked = bytes.copyOfRange(1, bytes.size - TRAILER)
            val number = (checked.first().toInt() and BYTE_MASK) - '0'.code
            return Frame(number, String(checked, 1, checked.size - 2, Charsets.ISO_8859_1), last = checked.last().toInt() == Ascii.ETX)
        }

        /** What keeps [bytes] from being a frame, or null when they are one. */
        private fun problem(bytes: ByteArray): String? {
            val size = bytes.size
            if (size < MIN_SIZE) return "A frame is at least $MIN_SIZE bytes"
            val checked = bytes.copyOfRange(1, size - TRAILER)
            val end = checked.last().toInt()
            val sent = String(bytes, size - TRAILER, 2, Charsets.ISO_8859_1)
            val number = (checked.first().toInt() and BYTE_MASK) - '0'.code
            return when {
                bytes.first().toInt() != Ascii.STX -> "A frame starts with STX"
                bytes[size - 2].toInt() != Ascii.CR || bytes[size - 1].toInt() != Ascii.LF -> "A frame ends with CR LF"
                end != Ascii.ETX && end != Ascii.ETB -> "A frame's text ends with ETX or ETB"
                !sent.equals(checksum(checked), ignoreCase = true) -> "Checksum $sent, but the frame sums to ${checksum(checked)}"
                number !in 0..MAX_NUMBER -> "Frame number ${checked.first().toInt().toChar()}"
                else -> null
            }
        }
    }
}

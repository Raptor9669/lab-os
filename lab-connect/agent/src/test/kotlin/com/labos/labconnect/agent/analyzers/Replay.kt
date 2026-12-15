package com.labos.labconnect.agent.analyzers

import com.labos.astm.ControlText
import com.labos.astm.Line
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration

/** One side's bytes in a recording: the analyzer's, or what the host must send back. */
internal class Step(
    val analyzer: Boolean,
    val bytes: ByteArray,
)

/** A recording in the replay corpus (tools/replay/corpus/README.md): `A` and `H` lines of bytes, and `#` comments. */
internal object Recording {
    fun read(file: Path): List<Step> =
        Files
            .readAllLines(file, Charsets.ISO_8859_1)
            .filter { it.isNotBlank() && !it.startsWith("#") }
            .map { line ->
                val side = line.substringBefore(' ')
                require(side == "A" || side == "H") { "A recording's lines start with A or H: $line" }
                Step(side == "A", ControlText.read(line.substringAfter(' ')))
            }

    /** Every byte the host must send, in order. */
    fun host(steps: List<Step>): String = steps.filterNot { it.analyzer }.joinToString("") { ControlText.write(it.bytes) }
}

/**
 * A line that plays a recording's analyzer bytes to the agent, and keeps what the agent sends.
 * It hands over the analyzer's next bytes only once the agent has sent everything the recording
 * has the host send before them, so the order of the conversation is checked, not only its bytes;
 * until then a read times out, and [idle] hears of it, so a test's clock can move on.
 */
internal class ReplayLine(
    private val steps: List<Step>,
    private val idle: () -> Unit = {},
) : Line {
    private val written = ByteArrayOutputStream()
    private var step = 0
    private var offset = 0
    private var hostBefore = 0
    private var waits = 0

    val sent: String get() = ControlText.write(written.toByteArray())

    override fun read(timeout: Duration): Int? {
        while (step < steps.size && !steps[step].analyzer) {
            hostBefore += steps[step].bytes.size
            step++
        }
        if (step == steps.size) throw EOFException("The recording is over")
        if (written.size() < hostBefore) {
            check(++waits < MAX_WAITS) {
                "The analyzer's next bytes wait for the host to send ${Recording.host(steps.take(step))}, but it sent $sent"
            }
            idle()
            return null
        }
        val bytes = steps[step].bytes
        val byte = bytes[offset++].toInt() and BYTE
        if (offset == bytes.size) {
            step++
            offset = 0
        }
        return byte
    }

    override fun write(bytes: ByteArray) = written.write(bytes)

    private companion object {
        const val BYTE = 0xFF
        const val MAX_WAITS = 1000
    }
}

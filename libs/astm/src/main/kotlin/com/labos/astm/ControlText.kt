package com.labos.astm

import java.io.ByteArrayOutputStream

/**
 * Bytes as readable text, for logs, recordings and tests: each control character LIS01-A2 or HL7 uses is
 * written as its name in angle brackets, such as `<STX>`, any other below a space as `<0x1F>`, and
 * every other byte as its ISO 8859-1 character.
 */
object ControlText {
    private val names =
        mapOf(
            Ascii.STX to "STX",
            Ascii.ETX to "ETX",
            Ascii.EOT to "EOT",
            Ascii.ENQ to "ENQ",
            Ascii.ACK to "ACK",
            Ascii.LF to "LF",
            Ascii.VT to "VT",
            Ascii.CR to "CR",
            Ascii.NAK to "NAK",
            Ascii.ETB to "ETB",
            Ascii.FS to "FS",
        )
    private val codes = names.entries.associate { (code, name) -> name to code }
    private val token = Regex("<(STX|ETX|EOT|ENQ|ACK|LF|CR|NAK|ETB|VT|FS|0x[0-9A-F]{2})>")
    private const val SPACE = 0x20
    private const val HEX = 16
    private const val MAX_BYTE = 0xFF

    fun write(bytes: ByteArray): String =
        buildString {
            bytes.forEach { byte ->
                val code = byte.toInt() and MAX_BYTE
                when {
                    code in names -> append('<').append(names[code]).append('>')
                    code < SPACE -> append("<0x%02X>".format(code))
                    else -> append(code.toChar())
                }
            }
        }

    /** The bytes [text] stands for; throws [IllegalArgumentException] for a character beyond ISO 8859-1. */
    fun read(text: String): ByteArray {
        val bytes = ByteArrayOutputStream()
        var at = 0
        while (at < text.length) {
            val match = token.matchAt(text, at)
            if (match != null) {
                val name = match.groupValues[1]
                bytes.write(codes[name] ?: name.removePrefix("0x").toInt(HEX))
                at = match.range.last + 1
            } else {
                val code = text[at].code
                require(code <= MAX_BYTE) { "${text[at]} isn't a byte" }
                bytes.write(code)
                at++
            }
        }
        return bytes.toByteArray()
    }
}

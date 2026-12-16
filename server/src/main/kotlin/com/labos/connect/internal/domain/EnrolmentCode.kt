package com.labos.connect.internal.domain

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.HexFormat

/**
 * A one-time code a device enrols with (ADR-042), or a signing helper pairs with (ADR-049): 12 characters of Crockford's base32, 60 random
 * bits, shown in three groups of four. Typed codes are read the way Crockford reads them: case,
 * spaces and dashes don't matter, and I and L read as 1, O as 0. Only [hash] is ever stored.
 */
class EnrolmentCode private constructor(
    /** The 12 characters, in capitals, without dashes. */
    private val value: String,
) {
    /** As staff see and type it, such as `7KQM-3XPD-W9TA`. */
    val display: String get() = value.chunked(GROUP).joinToString("-")

    /** SHA-256 of the code, in hex: what is stored, and looked up. */
    val hash: String get() = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.toByteArray()))

    override fun equals(other: Any?): Boolean = other is EnrolmentCode && other.value == value

    override fun hashCode(): Int = value.hashCode()

    override fun toString(): String = "EnrolmentCode(****)"

    companion object {
        const val LENGTH = 12
        private const val GROUP = 4
        private const val BITS_PER_CHARACTER = 5
        private const val ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"
        private val random = SecureRandom()
        private val separators = Regex("[\\s-]")

        /** A new random code. */
        fun issue(): EnrolmentCode {
            val bits = random.nextLong() ushr (Long.SIZE_BITS - LENGTH * BITS_PER_CHARACTER)
            val characters =
                (LENGTH - 1 downTo 0).map { position ->
                    ALPHABET[((bits ushr (position * BITS_PER_CHARACTER)) and (ALPHABET.length - 1).toLong()).toInt()]
                }
            return EnrolmentCode(characters.joinToString(""))
        }

        /** The code [entered] as typed, or null when it can't be one. */
        fun parse(entered: String): EnrolmentCode? {
            val read =
                entered
                    .replace(separators, "")
                    .uppercase()
                    .map {
                        when (it) {
                            'I', 'L' -> '1'
                            'O' -> '0'
                            else -> it
                        }
                    }.joinToString("")
            return read.takeIf { it.length == LENGTH && it.all(ALPHABET::contains) }?.let(::EnrolmentCode)
        }
    }
}

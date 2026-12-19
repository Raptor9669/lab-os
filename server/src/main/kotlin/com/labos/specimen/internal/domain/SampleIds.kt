package com.labos.specimen.internal.domain

import com.labos.platform.FieldError

/** A sample ID: what the label's barcode holds, and staff type when it won't scan (guide §6.4, ADR-041). */
@JvmInline
internal value class SampleId private constructor(
    val value: String,
) {
    override fun toString(): String = value

    /** The serial it holds: its first 9 digits. */
    val serial: Int get() = value.substring(0, SERIAL_DIGITS).toInt()

    companion object {
        /** The highest serial a lab can draw: 9 digits. */
        const val MAX_SERIAL = 999_999_999
        private const val SERIAL_DIGITS = 9
        private val FORMAT = Regex("^[0-9]{10}$")

        /** The ID of [serial]: its 9 digits, then their Damm check digit. */
        fun of(serial: Int): SampleId {
            require(serial in 1..MAX_SERIAL) { "No serial $serial" }
            val digits = serial.toString().padStart(SERIAL_DIGITS, '0')
            return SampleId(digits + Damm.checkDigit(digits))
        }

        /** [entered] as a sample ID, or the reason it isn't one, at [field]: Format or CheckDigit. */
        fun parse(
            entered: String,
            field: String,
        ): Result {
            val text = entered.trim()
            return when {
                !FORMAT.matches(text) -> Result.Refused(FieldError(field, "Format"))
                !Damm.checks(text) -> Result.Refused(FieldError(field, "CheckDigit"))
                else -> Result.Parsed(SampleId(text))
            }
        }

        /** An ID the database holds, which was checked as it was drawn. */
        fun stored(value: String): SampleId = SampleId(value)
    }

    sealed interface Result {
        data class Parsed(
            val id: SampleId,
        ) : Result

        data class Refused(
            val error: FieldError,
        ) : Result
    }
}

/**
 * The Damm check digit: it catches every single mistyped digit and every swap of two neighbouring
 * digits (H. M. Damm, Total anti-symmetrische Quasigruppen, 2004). Digits only.
 */
internal object Damm {
    private val TABLE =
        arrayOf(
            intArrayOf(0, 3, 1, 7, 5, 9, 8, 6, 4, 2),
            intArrayOf(7, 0, 9, 2, 1, 5, 4, 8, 6, 3),
            intArrayOf(4, 2, 0, 6, 8, 7, 1, 3, 5, 9),
            intArrayOf(1, 7, 5, 0, 9, 8, 3, 4, 2, 6),
            intArrayOf(6, 1, 2, 3, 0, 4, 5, 9, 7, 8),
            intArrayOf(3, 6, 7, 4, 2, 0, 9, 5, 8, 1),
            intArrayOf(5, 8, 6, 9, 7, 2, 0, 1, 3, 4),
            intArrayOf(8, 9, 4, 5, 3, 6, 2, 0, 1, 7),
            intArrayOf(9, 4, 3, 8, 6, 1, 7, 2, 0, 5),
            intArrayOf(2, 5, 8, 1, 4, 3, 6, 7, 9, 0),
        )

    /** The digit that, appended to [digits], makes them check. */
    fun checkDigit(digits: String): Char = '0' + interim(digits)

    /** Whether [digits], their check digit last, check. */
    fun checks(digits: String): Boolean = interim(digits) == 0

    private fun interim(digits: String): Int =
        digits.fold(0) { interim, digit ->
            require(digit in '0'..'9') { "Not a digit" }
            TABLE[interim][digit - '0']
        }
}

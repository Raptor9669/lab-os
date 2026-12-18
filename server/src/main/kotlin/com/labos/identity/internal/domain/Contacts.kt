package com.labos.identity.internal.domain

import com.labos.platform.EmailAddresses

/**
 * An Indian mobile number: ten digits, starting 6 to 9. Never a key: one number often covers a
 * whole family (plan §11), so many patients may share it.
 */
@JvmInline
value class MobileNumber private constructor(
    val digits: String,
) {
    val lastFour: String get() = digits.takeLast(LAST_DIGITS)

    override fun toString(): String = "MobileNumber(******$lastFour)"

    companion object {
        private const val LAST_DIGITS = 4
        private val FORMAT = Regex("^[6-9][0-9]{9}$")
        private val SEPARATORS = Regex("[ -]")
        private val COUNTRY_CODE = Regex("^(\\+91|0091|91(?=[6-9][0-9]{9}$)|0(?=[6-9][0-9]{9}$))")

        fun of(entered: String): MobileNumber = parse(entered) ?: throw InvalidMobileNumber()

        /** The number in [entered], written with or without +91, spaces or hyphens; null if it isn't one. */
        fun parse(entered: String): MobileNumber? =
            entered
                .replace(SEPARATORS, "")
                .replace(COUNTRY_CODE, "")
                .takeIf { FORMAT.matches(it) }
                ?.let(::MobileNumber)
    }
}

enum class ContactRelationship(
    val code: String,
) {
    SELF("self"),
    PARENT("parent"),
    SPOUSE("spouse"),
    CHILD("child"),
    SIBLING("sibling"),
    GUARDIAN("guardian"),
    RELATIVE("relative"),
    OTHER("other"),
    ;

    companion object {
        fun fromCode(code: String): ContactRelationship = entries.first { it.code == code }
    }
}

/** A number to reach the patient on, and whose it is: a parent's for a child, a son's for an elderly parent. */
data class Contact(
    val mobile: MobileNumber,
    val relationship: ContactRelationship,
)

/**
 * The patient's own email address, for reports by email (ADR-081): one mailbox, its domain in lower
 * case. Never a key: families share addresses as they share numbers.
 */
@JvmInline
value class EmailAddress private constructor(
    val value: String,
) {
    val masked: String get() = EmailAddresses.masked(value)

    override fun toString(): String = "EmailAddress($masked)"

    companion object {
        fun of(entered: String): EmailAddress = EmailAddresses.parse(entered)?.let(::EmailAddress) ?: throw InvalidEmail()

        fun fromStored(value: String): EmailAddress = EmailAddress(value)
    }
}

/** A postal pincode: six digits, never starting with 0. */
@JvmInline
value class Pincode private constructor(
    val value: String,
) {
    companion object {
        private val FORMAT = Regex("^[1-9][0-9]{5}$")

        fun of(entered: String): Pincode = entered.trim().takeIf { FORMAT.matches(it) }?.let(::Pincode) ?: throw InvalidPincode()
    }
}

/** Where the patient lives. Either part may be missing. */
data class Address(
    val line: String?,
    val pincode: Pincode?,
) {
    init {
        require(line == null || line.length <= MAX_LINE_LENGTH) { "An address line has at most $MAX_LINE_LENGTH characters" }
    }

    companion object {
        const val MAX_LINE_LENGTH = 500
    }
}

/**
 * Free text the desk types, checked so that an Aadhaar number never ends up stored in it (plan
 * §4.2, Aadhaar Act s.29). An Aadhaar number has 12 digits, doesn't start with 0 or 1, and ends
 * with a Verhoeff check digit (UIDAI); the check keeps other 12-digit numbers, such as a mobile
 * number written with 91 in front, from being refused nine times in ten.
 */
internal object FreeText {
    private val TWELVE_DIGITS = Regex("""(?<!\d)[2-9]\d{3}[ -]?\d{4}[ -]?\d{4}(?!\d)""")
    private val SEPARATORS = Regex("[ -]")

    fun requireNoAadhaar(text: String) {
        val found = TWELVE_DIGITS.findAll(text).any { Verhoeff.isValid(it.value.replace(SEPARATORS, "")) }
        if (found) throw AadhaarNumberNotAllowed()
    }
}

/** The Verhoeff check-digit scheme, which Aadhaar numbers use. */
internal object Verhoeff {
    private val MULTIPLY =
        arrayOf(
            intArrayOf(0, 1, 2, 3, 4, 5, 6, 7, 8, 9),
            intArrayOf(1, 2, 3, 4, 0, 6, 7, 8, 9, 5),
            intArrayOf(2, 3, 4, 0, 1, 7, 8, 9, 5, 6),
            intArrayOf(3, 4, 0, 1, 2, 8, 9, 5, 6, 7),
            intArrayOf(4, 0, 1, 2, 3, 9, 5, 6, 7, 8),
            intArrayOf(5, 9, 8, 7, 6, 0, 4, 3, 2, 1),
            intArrayOf(6, 5, 9, 8, 7, 1, 0, 4, 3, 2),
            intArrayOf(7, 6, 5, 9, 8, 2, 1, 0, 4, 3),
            intArrayOf(8, 7, 6, 5, 9, 3, 2, 1, 0, 4),
            intArrayOf(9, 8, 7, 6, 5, 4, 3, 2, 1, 0),
        )
    private val PERMUTE =
        arrayOf(
            intArrayOf(0, 1, 2, 3, 4, 5, 6, 7, 8, 9),
            intArrayOf(1, 5, 7, 6, 2, 8, 3, 0, 9, 4),
            intArrayOf(5, 8, 0, 3, 7, 9, 6, 1, 4, 2),
            intArrayOf(8, 9, 1, 6, 0, 4, 3, 5, 2, 7),
            intArrayOf(9, 4, 5, 3, 1, 2, 8, 7, 6, 0),
            intArrayOf(4, 2, 8, 6, 5, 7, 3, 9, 0, 1),
            intArrayOf(2, 7, 9, 3, 8, 0, 6, 4, 1, 5),
            intArrayOf(7, 0, 4, 6, 9, 1, 3, 2, 5, 8),
        )
    private val INVERSE = intArrayOf(0, 4, 3, 2, 1, 5, 6, 7, 8, 9)

    /** Whether [digits], check digit last, pass the check. */
    fun isValid(digits: String): Boolean = digits.isNotEmpty() && digits.all(Char::isDigit) && checksum(digits, 0) == 0

    /** The check digit to append to [digits]. */
    fun checkDigit(digits: String): Int {
        require(digits.isNotEmpty() && digits.all(Char::isDigit)) { "Only digits have a check digit" }
        return INVERSE[checksum(digits, 1)]
    }

    private fun checksum(
        digits: String,
        offset: Int,
    ): Int =
        digits.reversed().foldIndexed(0) { index, check, digit ->
            MULTIPLY[check][PERMUTE[(index + offset) % PERMUTE.size][digit.digitToInt()]]
        }
}

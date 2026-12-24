package com.labos.identity.internal.domain

import java.util.Locale

/**
 * A patient's ABHA number, the 14 digits of their national health account (ADR-119), as they gave
 * it: ABDM hasn't confirmed it. Shown in full only to staff who see the patient's record.
 */
@JvmInline
value class AbhaNumber private constructor(
    val digits: String,
) {
    override fun toString(): String = "AbhaNumber(**********${digits.takeLast(SHOWN)})"

    companion object {
        private const val DIGITS = 14
        private const val SHOWN = 4
        private val SEPARATORS = Regex("[ -]")

        /** Refuses anything else, and an Aadhaar number by name, since the two are easily mixed up. */
        fun of(entered: String): AbhaNumber {
            FreeText.requireNoAadhaar(entered)
            return parse(entered) ?: throw InvalidAbhaNumber()
        }

        /** The number in [entered], written with or without spaces or hyphens; null if it isn't one. */
        fun parse(entered: String): AbhaNumber? =
            entered
                .replace(SEPARATORS, "")
                .takeIf { digits -> digits.length == DIGITS && digits.all { it in '0'..'9' } }
                ?.let(::AbhaNumber)

        fun fromStored(value: String): AbhaNumber = AbhaNumber(value)
    }
}

/** A patient's ABHA address, such as `name@abdm`, in lower case (ADR-119). */
@JvmInline
value class AbhaAddress private constructor(
    val value: String,
) {
    override fun toString(): String = "AbhaAddress(***${value.substring(value.indexOf('@'))})"

    companion object {
        private const val MAX_LENGTH = 60
        private val FORMAT = Regex("^[a-z0-9]([a-z0-9._]*[a-z0-9])?@[a-z]{2,20}$")

        fun of(entered: String): AbhaAddress {
            FreeText.requireNoAadhaar(entered)
            return parse(entered) ?: throw InvalidAbhaAddress()
        }

        /** The address in [entered], in any letter case; null if it isn't one. */
        fun parse(entered: String): AbhaAddress? =
            entered
                .trim()
                .lowercase(Locale.ROOT)
                .takeIf { it.length <= MAX_LENGTH && FORMAT.matches(it) }
                ?.let(::AbhaAddress)

        fun fromStored(value: String): AbhaAddress = AbhaAddress(value)
    }
}

/** What a patient gave of their ABHA: either, both or neither. */
data class Abha(
    val number: AbhaNumber? = null,
    val address: AbhaAddress? = null,
) {
    companion object {
        /** [number] and [address] as the desk typed them; a blank one is none. */
        fun of(
            number: String?,
            address: String?,
        ): Abha =
            Abha(number?.takeIf { it.isNotBlank() }?.let(AbhaNumber::of), address?.takeIf { it.isNotBlank() }?.let(AbhaAddress::of))
    }
}

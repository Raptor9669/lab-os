package com.labos.identity.internal.domain

import java.util.Locale

/**
 * The patient's ID in the lab's own LIS, or in the system it used before Lab OS (ADR-036). Kept
 * in capitals, so the desk finds `ab-12` as `AB-12`; no two of a lab's patients share one.
 */
@JvmInline
value class LabReference private constructor(
    val value: String,
) {
    override fun toString(): String = value

    companion object {
        const val MAX_LENGTH = 40
        private val FORMAT = Regex("^[A-Z0-9][A-Z0-9/._-]{0,${MAX_LENGTH - 1}}$")

        /** The reference in [entered], in capitals; refused when it isn't one, or may be an Aadhaar number. */
        fun of(entered: String): LabReference {
            val reference = entered.trim().uppercase(Locale.ROOT)
            if (!FORMAT.matches(reference)) throw InvalidLabReference()
            FreeText.requireNoAadhaar(reference)
            return LabReference(reference)
        }

        fun fromStored(value: String): LabReference = LabReference(value)
    }
}

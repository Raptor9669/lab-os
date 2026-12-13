package com.labos.platform.internal.logging

import ch.qos.logback.classic.PatternLayout
import ch.qos.logback.classic.spi.ILoggingEvent
import net.logstash.logback.mask.ValueMasker
import tools.jackson.core.TokenStreamContext

/**
 * The last line of defence against patient data in logs (implementation guide §8.6). Code logs IDs,
 * never values; this mask catches what slips through anyway: email addresses, Indian mobile
 * numbers and 12-digit numbers such as Aadhaar. UUIDs are left alone.
 */
object PersonalDataMask {
    private val EMAIL = Regex("""[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}""")
    private val TWELVE_DIGITS = Regex("""(?<![\w-])\d{4}[ -]?\d{4}[ -]?\d{4}(?![\w-])""")
    private val MOBILE = Regex("""(?<![\w-])(?:\+?91[ -]?)?[6-9]\d{4}[ -]?\d{5}(?![\w-])""")

    fun mask(text: String): String =
        text
            .replace(EMAIL, "[email]")
            .replace(MOBILE, "[phone]")
            .replace(TWELVE_DIGITS, "[number]")
}

/** The masked console layout for development and tests. */
class MaskingPatternLayout : PatternLayout() {
    override fun doLayout(event: ILoggingEvent): String = PersonalDataMask.mask(super.doLayout(event))
}

/** Masks every string value in production's JSON logs. Returning null leaves a value unchanged. */
class PersonalDataValueMasker : ValueMasker {
    override fun mask(
        context: TokenStreamContext?,
        value: Any?,
    ): Any? {
        if (value !is CharSequence) return null
        val original = value.toString()
        return PersonalDataMask.mask(original).takeIf { it != original }
    }
}

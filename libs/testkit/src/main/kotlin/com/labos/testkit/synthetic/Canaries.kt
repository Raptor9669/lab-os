package com.labos.testkit.synthetic

import java.time.LocalDate
import java.time.Period

/**
 * Marker values for the log-leak check (implementation guide §8.6). They form an ordinary-looking
 * household, so they travel every path real patient data would, but the family name is invented
 * and the generator never produces any of them elsewhere: finding one in a log can only mean
 * personal data leaked there.
 */
object Canaries {
    val MOTHER = ScriptedPerson(PersonName("Ojasvini", "Kanaryavanshi"), PersonName("ओजस्विनी", "कनार्यवंशी"))
    val SON = ScriptedPerson(PersonName("Tejomay", "Kanaryavanshi"), PersonName("तेजोमय", "कनार्यवंशी"))
    const val MOBILE = "6000000917"
    const val EMAIL = "ojasvini.kanaryavanshi@example.com"

    /** Every value the log-leak check looks for. */
    val values: List<String> =
        buildList {
            listOf(MOTHER, SON).flatMap { listOf(it.latin, it.devanagari) }.forEach { name ->
                add(name.given)
                name.family?.let(::add)
            }
            add(MOBILE)
            add(EMAIL)
        }.distinct()

    /** The canary values in [text], however a number in it is spaced or hyphenated and whatever its case. */
    fun findIn(text: String): List<String> {
        val compact = text.replace(NUMBER_SEPARATORS, "")
        return values.filter { text.contains(it, ignoreCase = true) || compact.contains(it, ignoreCase = true) }
    }

    internal fun household(asOf: LocalDate): SyntheticHousehold {
        fun member(
            person: ScriptedPerson,
            sex: Sex,
            dateOfBirth: LocalDate,
            email: String?,
        ) = SyntheticPerson(
            latinName = person.latin,
            devanagariName = person.devanagari,
            registeredIn = Script.LATIN,
            sex = sex,
            dateOfBirth = dateOfBirth,
            ageYears = Period.between(dateOfBirth, asOf).years,
            mobile = MOBILE,
            email = email,
            pincode = PINCODE,
            household = HOUSEHOLD,
        )
        return SyntheticHousehold(
            HOUSEHOLD,
            listOf(
                member(MOTHER, Sex.FEMALE, asOf.minusYears(MOTHER_AGE).minusDays(DAYS_PAST_BIRTHDAY), EMAIL),
                member(SON, Sex.MALE, asOf.minusYears(SON_AGE).minusDays(DAYS_PAST_BIRTHDAY), email = null),
            ),
        )
    }

    /** A canary person's name in both scripts. */
    data class ScriptedPerson(
        val latin: PersonName,
        val devanagari: PersonName,
    )

    /** The canary household is always the first. */
    internal const val HOUSEHOLD = 0
    private const val PINCODE = "110001"
    private const val MOTHER_AGE = 41L
    private const val SON_AGE = 9L
    private const val DAYS_PAST_BIRTHDAY = 100L
    private val NUMBER_SEPARATORS = Regex("[ -]")
}

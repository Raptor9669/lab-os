package com.labos.identity.internal.domain

import java.time.LocalDate
import java.time.Period

enum class BirthDatePrecision(
    val code: String,
) {
    /** The patient knows the date. */
    EXACT("exact"),

    /** The patient knows the year only; the date is 1 July of it. */
    YEAR("year"),

    /** Worked out from the age the patient gave ("45Y", "8M", "12D") on the day they registered. */
    ESTIMATED("estimated"),
    ;

    companion object {
        fun fromCode(code: String): BirthDatePrecision = entries.first { it.code == code }
    }
}

enum class AgeUnit(
    val code: String,
) {
    YEARS("years"),
    MONTHS("months"),
    DAYS("days"),
    ;

    companion object {
        fun fromCode(code: String): AgeUnit = entries.first { it.code == code }
    }
}

/** What the desk entered for the birth date: exactly one of a date, a year or an age. */
sealed interface BirthInput {
    data class OnDate(
        val date: LocalDate,
    ) : BirthInput

    data class InYear(
        val year: Int,
    ) : BirthInput

    data class AtAge(
        val value: Int,
        val unit: AgeUnit,
    ) : BirthInput
}

/**
 * A birth date with its precision (implementation guide §22.7; plan §11: many patients know only
 * their age). Reference ranges need an age, so every patient has a date, estimated when need be.
 */
data class BirthDate(
    val date: LocalDate,
    val precision: BirthDatePrecision,
) {
    fun ageOn(day: LocalDate): Age = Period.between(date, day).let { Age(it.years, it.months, it.days) }

    companion object {
        const val MAX_AGE_YEARS = 150
        private const val MID_YEAR_MONTH = 7
        private const val MAX_AGE_DAYS = MAX_AGE_YEARS * 366

        /**
         * The birth date [input] gives on [today], in IST. A year alone means 1 July of it, or
         * today for a baby born this year before July.
         */
        fun of(
            input: BirthInput,
            today: LocalDate,
        ): BirthDate {
            val birthDate =
                when (input) {
                    is BirthInput.OnDate -> {
                        BirthDate(input.date, BirthDatePrecision.EXACT)
                    }

                    is BirthInput.InYear -> {
                        if (input.year !in (today.year - MAX_AGE_YEARS)..today.year) throw BirthDateOutOfRange()
                        BirthDate(minOf(LocalDate.of(input.year, MID_YEAR_MONTH, 1), today), BirthDatePrecision.YEAR)
                    }

                    is BirthInput.AtAge -> {
                        BirthDate(before(today, input), BirthDatePrecision.ESTIMATED)
                    }
                }
            val earliest = today.minusYears(MAX_AGE_YEARS.toLong())
            if (birthDate.date.isAfter(today) || birthDate.date.isBefore(earliest)) throw BirthDateOutOfRange()
            return birthDate
        }

        private fun before(
            today: LocalDate,
            age: BirthInput.AtAge,
        ): LocalDate {
            if (age.value !in 0..MAX_AGE_DAYS) throw BirthDateOutOfRange()
            val value = age.value.toLong()
            return when (age.unit) {
                AgeUnit.YEARS -> today.minusYears(value)
                AgeUnit.MONTHS -> today.minusMonths(value)
                AgeUnit.DAYS -> today.minusDays(value)
            }
        }
    }
}

/** An age in whole years, months and days, which the staff web shows as 45Y, 8M or 12D. */
data class Age(
    val years: Int,
    val months: Int,
    val days: Int,
)

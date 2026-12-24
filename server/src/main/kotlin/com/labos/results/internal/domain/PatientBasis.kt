package com.labos.results.internal.domain

import com.labos.catalog.FormulaPatient
import com.labos.catalog.RangeSex
import com.labos.catalog.Trimester
import com.labos.identity.Sex
import com.labos.orders.VisitSummary
import com.labos.platform.IST
import java.time.Instant
import java.time.temporal.ChronoUnit

/** What a patient's values are read against: the sex, the age and the pregnancy when the sample was collected. */
data class PatientBasis(
    val sex: Sex,
    val ageDays: Int,
    val pregnancy: PregnancyStage = PregnancyStage.NONE,
    /**
     * The youngest and oldest they may have been, in days: [ageDays] both, unless they gave only a year
     * or an age when they registered (ADR-128).
     */
    val ageFromDays: Int = ageDays,
    val ageToDays: Int = ageDays,
) {
    init {
        require(ageDays in ageFromDays..ageToDays) { "An age lies between the youngest and oldest it may be" }
    }

    val ageUncertain: Boolean get() = ageFromDays != ageToDays

    /** Who a formula is worked out for (ADR-149), of a sample [collectedAt]. */
    fun forFormula(collectedAt: Instant): FormulaPatient {
        val day = collectedAt.atZone(IST).toLocalDate()
        val years = { days: Int -> ChronoUnit.YEARS.between(day.minusDays(days.toLong()), day).toInt() }
        return FormulaPatient(
            sex =
                when (sex) {
                    Sex.FEMALE -> RangeSex.FEMALE
                    Sex.MALE -> RangeSex.MALE
                    Sex.OTHER -> null
                },
            ageYears = years(ageDays),
            youngestYears = years(ageFromDays),
        )
    }

    companion object {
        /** [visit]'s patient on the day, in IST, their sample was [collectedAt]. */
        fun of(
            visit: VisitSummary,
            collectedAt: Instant,
        ): PatientBasis =
            PatientBasis(
                visit.patientSex,
                PatientAge.inDays(visit.patientBirthDate, collectedAt),
                PregnancyStage.of(visit.pregnancy, collectedAt),
                ageFromDays = PatientAge.inDays(visit.patientBorn.until, collectedAt),
                ageToDays = PatientAge.inDays(visit.patientBorn.from, collectedAt),
            )
    }
}

/**
 * How far a pregnancy was when a sample was collected (ADR-110). The first trimester ends with 13
 * weeks and 6 days and the second with 27 weeks and 6 days, as ACOG counts them.
 */
enum class PregnancyStage(
    val code: String,
    val trimester: Trimester? = null,
) {
    /** Not pregnant, or not asked. */
    NONE("none"),

    /** Pregnant, for a number of weeks nobody recorded. */
    UNKNOWN("unknown"),
    FIRST("first", Trimester.FIRST),
    SECOND("second", Trimester.SECOND),
    THIRD("third", Trimester.THIRD),
    ;

    companion object {
        private const val WEEK = 7
        private const val SECOND_FROM = 14 * WEEK
        private const val THIRD_FROM = 28 * WEEK

        fun fromCode(code: String): PregnancyStage = entries.first { it.code == code }

        /** [pregnancy], as the visit records it, on the day in IST a sample was [collectedAt]. */
        fun of(
            pregnancy: VisitSummary.Pregnancy?,
            collectedAt: Instant,
        ): PregnancyStage {
            if (pregnancy == null) return NONE
            val weeks = pregnancy.weeks ?: return UNKNOWN
            val since = ChronoUnit.DAYS.between(pregnancy.asOf, collectedAt.atZone(IST).toLocalDate()).coerceAtLeast(0)
            val days = weeks * WEEK + since
            return when {
                days < SECOND_FROM -> FIRST
                days < THIRD_FROM -> SECOND
                else -> THIRD
            }
        }
    }
}

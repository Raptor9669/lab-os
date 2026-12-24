package com.labos.specimen.internal.domain

import com.labos.catalog.CollectionMoment
import com.labos.catalog.CollectionTiming
import com.labos.identity.Sex
import com.labos.orders.VisitSummary
import java.time.LocalDate
import java.time.Period
import java.util.Locale

/**
 * What one sample's label prints (ADR-042), each line in capital ASCII letters, cut to fit a
 * 50 mm by 25 mm label: two patient identifiers, the name and the patient ID (plan §3.3), with
 * the patient's sex and age; the sample ID, as a barcode and as text; the tube; the tests; and
 * the visit number, with the sample's place among the visit's samples.
 */
internal data class Label(
    val name: String,
    /** The patient ID, sex and age: `P00000123 F 34Y`. */
    val patient: String,
    val sampleId: String,
    val tube: String,
    val tests: String,
    /** The visit number and the sample's place: `GGN1-271015-0042 1/3`. */
    val visit: String,
)

internal object Labels {
    /** The most letters of the name a label prints. */
    const val NAME_LENGTH = 22

    /** The most letters of the tests' codes a label prints, with how many it leaves out. */
    const val TESTS_LENGTH = 30

    /**
     * The label of [specimen], one of [samples] of [visit], on [today], an IST day. [name] is the
     * patient's name already in capital Latin letters.
     */
    fun of(
        specimen: Specimen,
        samples: Int,
        visit: VisitSummary,
        name: String,
        today: LocalDate,
    ): Label =
        Label(
            name = name.take(NAME_LENGTH).trimEnd(),
            patient = "${visit.patientNumber} ${sex(visit.patientSex)} ${age(visit.patientBirthDate, today)}",
            sampleId = specimen.sampleId.value,
            tube = specimen.tube.code.uppercase(Locale.ROOT),
            tests =
                tests(
                    visit.items.filter { it.id in specimen.items }.map { it.testCode.uppercase(Locale.ROOT) },
                    specimen.timing?.let(::timing),
                ),
            visit = "${visit.number} ${specimen.position}/$samples",
        )

    /**
     * A pre-printed downtime label for [sampleId] at the site with [siteCode] (ADR-092): its barcode,
     * the site and the word DOWNTIME, with its top lines left blank to write the patient's name on.
     */
    fun downtime(
        sampleId: SampleId,
        siteCode: String,
    ): Label =
        Label(
            name = "",
            patient = "",
            sampleId = sampleId.value,
            tube = DOWNTIME,
            tests = "",
            visit = siteCode.uppercase(Locale.ROOT),
        )

    /** What a downtime label prints in place of the tube. */
    const val DOWNTIME = "DOWNTIME"

    /** The age in its largest whole unit, as labs write it: `34Y`, `8M`, `12D`. */
    fun age(
        birthDate: LocalDate,
        today: LocalDate,
    ): String {
        val age = Period.between(birthDate, today)
        return when {
            age.years > 0 -> "${age.years}Y"
            age.months > 0 -> "${age.months}M"
            else -> "${maxOf(age.days, 0)}D"
        }
    }

    fun sex(sex: Sex): String =
        when (sex) {
            Sex.FEMALE -> "F"
            Sex.MALE -> "M"
            Sex.OTHER -> "O"
        }

    /**
     * As many of [codes] as fit, in order, then how many are left out: `CBC LFT KFT +2`. A sample
     * taken at a [timing] says it first: `2H AFTER MEAL PPBS`.
     */
    fun tests(
        codes: List<String>,
        timing: String? = null,
    ): String {
        val first = listOfNotNull(timing)
        val all = (first + codes).joinToString(" ")
        if (all.length <= TESTS_LENGTH || codes.size == 1) return all.take(TESTS_LENGTH)
        return (codes.size - 1 downTo 0)
            .map { shown -> (first + codes.take(shown) + "+${codes.size - shown}").joinToString(" ") }
            .first { it.length <= TESTS_LENGTH }
    }

    /** When a sample is taken, for whoever takes it: `FASTING`, `90M AFTER DOSE`. */
    fun timing(timing: CollectionTiming): String {
        val after =
            timing.minutesAfter?.let { minutes ->
                if (minutes % MINUTES_IN_HOUR == 0) "${minutes / MINUTES_IN_HOUR}H" else "${minutes}M"
            }
        return when (timing.moment) {
            CollectionMoment.FASTING -> "FASTING"
            CollectionMoment.BEFORE_DOSE -> "BEFORE DOSE"
            CollectionMoment.AFTER_MEAL -> "$after AFTER MEAL"
            CollectionMoment.AFTER_DOSE -> "$after AFTER DOSE"
        }
    }

    private const val MINUTES_IN_HOUR = 60
}

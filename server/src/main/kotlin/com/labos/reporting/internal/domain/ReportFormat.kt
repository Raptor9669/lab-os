package com.labos.reporting.internal.domain

import com.labos.catalog.CollectionMoment
import com.labos.catalog.CollectionTiming
import com.labos.catalog.Tube
import com.labos.identity.Sex
import com.labos.platform.CouncilRegistration
import com.labos.platform.Department
import com.labos.platform.IST
import com.labos.platform.Qualification
import com.labos.results.ValueFlag
import com.labos.specimen.SampleRemark
import java.time.Instant
import java.time.LocalDate
import java.time.Period
import java.time.format.DateTimeFormatter
import java.util.Base64
import java.util.Locale

/** How reports write each kind of value (implementation guide §10.2): in English, the report's legal language. */
object ReportFormat {
    private val DATE_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("dd-MM-yyyy HH:mm", Locale.ROOT)

    private val DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("dd-MM-yyyy", Locale.ROOT)
    private val TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT)

    /** [at] in India's time, as `16-12-2026 09:12`. */
    fun dateTime(at: Instant): String = DATE_TIME.format(at.atZone(IST))

    /** The day of [at] in India, as `16-12-2026`. */
    fun date(at: Instant): String = DATE.format(at.atZone(IST))

    /** The time of [at] in India, as `09:12`. */
    fun time(at: Instant): String = TIME.format(at.atZone(IST))

    /** A postgraduate qualification as reports print it, such as `MD (Pathology)`. */
    fun qualification(qualification: Qualification): String =
        "${qualification.degree.name} (${qualification.subject.name.lowercase().replaceFirstChar(Char::uppercase)})"

    /** A council registration as reports print it, such as `Haryana Medical Council, Reg. No. HMC/2011/0451`. */
    fun registration(registration: CouncilRegistration): String = "${registration.council}, Reg. No. ${registration.number}"

    /** A patient's initials for the verification page, such as `A. V.`: never the whole name (guide §10.6). */
    fun initials(name: String): String =
        name
            .split(' ')
            .filter { word -> word.firstOrNull()?.isLetter() == true }
            .joinToString(" ") { "${it.first().uppercaseChar()}." }

    /** The age on [on] of someone born on [birthDate], in its largest whole unit: `34 years`, `8 months`, `12 days`. */
    fun age(
        birthDate: LocalDate,
        on: LocalDate,
    ): String {
        val age = Period.between(birthDate, on)
        return when {
            age.years > 0 -> count(age.years, "year")
            age.months > 0 -> count(age.months, "month")
            else -> count(maxOf(age.days, 0), "day")
        }
    }

    /** A referring practitioner as a report names them: `Dr A. Mehta`, with their qualification after a comma when known. */
    fun practitioner(
        fullName: String,
        qualification: String?,
    ): String = listOfNotNull("Dr $fullName", qualification).joinToString(", ")

    fun sex(sex: Sex): String =
        when (sex) {
            Sex.FEMALE -> "Female"
            Sex.MALE -> "Male"
            Sex.OTHER -> "Other"
        }

    /** A department, as a report's heading names it; tests whose version names none are under "Other tests". */
    fun department(department: Department?): String =
        when (department) {
            Department.HAEMATOLOGY -> "Haematology"
            Department.CLINICAL_PATHOLOGY -> "Clinical pathology"
            Department.BIOCHEMISTRY -> "Biochemistry"
            Department.MICROBIOLOGY -> "Microbiology"
            Department.HISTOPATHOLOGY -> "Histopathology"
            Department.CYTOPATHOLOGY -> "Cytopathology"
            null -> "Other tests"
        }

    /** The tube a test's sample was collected in, by the name labs use for it. */
    fun tube(tube: Tube): String =
        when (tube) {
            Tube.EDTA -> "EDTA"
            Tube.SERUM -> "Serum"
            Tube.FLUORIDE -> "Fluoride"
            Tube.CITRATE -> "Citrate"
            Tube.HEPARIN -> "Heparin"
            Tube.URINE -> "Urine"
            Tube.STOOL -> "Stool"
            Tube.OTHER -> "Other"
        }

    /**
     * What a test was measured in and when it was taken (ISO 15189:2022 §7.4.1.6, ADR-131), such as
     * `Plasma specimen (fluoride), 2 h after a meal`: the [specimens] the base catalogue names, with the [tube]
     * unless a name already says it.
     */
    fun sample(
        specimens: List<String>,
        tube: Tube,
        timing: CollectionTiming?,
    ): String {
        val container = tube(tube).takeUnless { tube == Tube.OTHER }
        val measured = specimens.joinToString(" and ")
        val named =
            when {
                measured.isEmpty() -> tube(tube)
                container == null || measured.contains(container, ignoreCase = true) -> measured
                else -> "$measured (${if (tube == Tube.EDTA) container else container.lowercase(Locale.ROOT)})"
            }
        return listOfNotNull(named, timing?.let(::timing)).joinToString(", ")
    }

    /** What was wrong with a sample the lab accepted, or null when nothing was; a pathologist approves the words (ADR-145). */
    fun sampleRemarks(remarks: List<SampleRemark>): String? =
        remarks
            .joinToString(", ") {
                when (it) {
                    SampleRemark.HAEMOLYSED -> "haemolysed"
                    SampleRemark.LIPAEMIC -> "lipaemic"
                    SampleRemark.ICTERIC -> "icteric"
                    SampleRemark.LOW_VOLUME -> "less sample than required"
                    SampleRemark.PAST_STABILITY -> "past its stability limit"
                }
            }.ifEmpty { null }

    /** When a sample was taken, as a report writes it: `fasting`, `1 h 30 min after a meal`. */
    fun timing(timing: CollectionTiming): String {
        val minutes = timing.minutesAfter ?: 0
        val after =
            listOfNotNull(
                (minutes / MINUTES_IN_HOUR).takeIf { it > 0 }?.let { "$it h" },
                (minutes % MINUTES_IN_HOUR).takeIf { it > 0 }?.let { "$it min" },
            ).joinToString(" ")
        return when (timing.moment) {
            CollectionMoment.FASTING -> "fasting"
            CollectionMoment.BEFORE_DOSE -> "before the dose"
            CollectionMoment.AFTER_MEAL -> "$after after a meal"
            CollectionMoment.AFTER_DOSE -> "$after after the dose"
        }
    }

    /**
     * A UCUM unit as print writes it, the same unit in other letters: `10*3/uL` as `10³/µL`,
     * `u[IU]/mL` as `µIU/mL`, `{cells}/uL` as `cells/µL`. Null, for a value reported as text, is empty.
     */
    fun unit(ucum: String?): String {
        if (ucum == null) return ""
        val powers = POWER_OF_TEN.replace(ucum) { match -> "10" + match.groupValues[1].map { SUPERSCRIPTS.getValue(it) }.joinToString("") }
        val micro = MICRO.replace(powers, "µ")
        return micro.replace(BRACKETS, "").replace('_', ' ')
    }

    /** The limits a value was flagged against, each as its line writes it: `12.0–15.5`, `≤ 5.0`, `≥ 40`, or empty for none. */
    fun range(
        low: String?,
        high: String?,
    ): String =
        when {
            low != null && high != null -> "$low–$high"
            high != null -> "≤ $high"
            low != null -> "≥ $low"
            else -> ""
        }

    /** [png]'s bytes as a data URI the template's image takes, so the PDF holds them itself. */
    fun pngDataUri(png: ByteArray): String = "data:image/png;base64," + Base64.getEncoder().encodeToString(png)

    /**
     * The mark a value outside its range carries, L below it and H above it, LL and HH beyond its
     * critical limits (ADR-068), and an abnormal answer A (ADR-067).
     */
    fun flag(flag: ValueFlag?): String =
        when (flag) {
            ValueFlag.LOW -> "L"
            ValueFlag.HIGH -> "H"
            ValueFlag.CRITICAL_LOW -> "LL"
            ValueFlag.CRITICAL_HIGH -> "HH"
            ValueFlag.ABNORMAL -> "A"
            else -> ""
        }

    /** What each mark of [flags] says, for the key the report prints under its tests (ADR-131), in one order. */
    fun flagKey(flags: Collection<ValueFlag>): List<String> =
        FLAG_MEANINGS.filterKeys { it in flags }.map { (flag, meaning) -> "${flag(flag)} $meaning" }

    private fun count(
        value: Int,
        unit: String,
    ): String = if (value == 1) "1 $unit" else "$value ${unit}s"

    private const val MINUTES_IN_HOUR = 60

    private val FLAG_MEANINGS =
        linkedMapOf(
            ValueFlag.LOW to "below the reference interval",
            ValueFlag.HIGH to "above the reference interval",
            ValueFlag.CRITICAL_LOW to "below the critical limit",
            ValueFlag.CRITICAL_HIGH to "above the critical limit",
            ValueFlag.ABNORMAL to "abnormal",
        )

    private val POWER_OF_TEN = Regex("10\\*([0-9]+)")

    /** UCUM's micro prefix: a lower-case u that starts a unit symbol, never the U of enzyme units. */
    private val MICRO = Regex("(?<![A-Za-z])u(?=[A-Za-z\\[])")
    private val BRACKETS = Regex("[\\[\\]{}]")
    private val SUPERSCRIPTS = "0123456789".zip("⁰¹²³⁴⁵⁶⁷⁸⁹").toMap()
}

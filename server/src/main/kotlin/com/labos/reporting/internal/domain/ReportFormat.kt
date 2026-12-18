package com.labos.reporting.internal.domain

import com.labos.catalog.Tube
import com.labos.identity.Sex
import com.labos.platform.CouncilRegistration
import com.labos.platform.Department
import com.labos.platform.IST
import com.labos.platform.Qualification
import com.labos.results.ValueFlag
import java.math.BigDecimal
import java.math.RoundingMode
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
     * A UCUM unit as print writes it, the same unit in other letters: `10*3/uL` as `10³/µL`,
     * `u[IU]/mL` as `µIU/mL`, `{cells}/uL` as `cells/µL`. Null, for a value reported as text, is empty.
     */
    fun unit(ucum: String?): String {
        if (ucum == null) return ""
        val powers = POWER_OF_TEN.replace(ucum) { match -> "10" + match.groupValues[1].map { SUPERSCRIPTS.getValue(it) }.joinToString("") }
        val micro = MICRO.replace(powers, "µ")
        return micro.replace(BRACKETS, "").replace('_', ' ')
    }

    /**
     * The limits a value was flagged against, to its parameter's [decimals] as the bench shows them:
     * `12.0–15.5`, `≤ 5.0`, `≥ 40`, or empty for none. The catalogue never gives a limit more decimals
     * than its parameter has, so this only pads.
     */
    fun range(
        low: BigDecimal?,
        high: BigDecimal?,
        decimals: Int?,
    ): String {
        val shownLow = low?.let { limit(it, decimals) }
        val shownHigh = high?.let { limit(it, decimals) }
        return when {
            shownLow != null && shownHigh != null -> "$shownLow–$shownHigh"
            shownHigh != null -> "≤ $shownHigh"
            shownLow != null -> "≥ $shownLow"
            else -> ""
        }
    }

    /** A range limit to [decimals]; as given when its parameter is reported as text. */
    fun limit(
        value: BigDecimal,
        decimals: Int?,
    ): String = (if (decimals == null) value else value.setScale(decimals, RoundingMode.UNNECESSARY)).toPlainString()

    /**
     * The mark a value outside its range carries, L below it and H above it, LL and HH beyond its
     * critical limits (ADR-068), and an abnormal answer A (ADR-067).
     */

    /** [png]'s bytes as a data URI the template's image takes, so the PDF holds them itself. */
    fun pngDataUri(png: ByteArray): String = "data:image/png;base64," + Base64.getEncoder().encodeToString(png)

    fun flag(flag: ValueFlag?): String =
        when (flag) {
            ValueFlag.LOW -> "L"
            ValueFlag.HIGH -> "H"
            ValueFlag.CRITICAL_LOW -> "LL"
            ValueFlag.CRITICAL_HIGH -> "HH"
            ValueFlag.ABNORMAL -> "A"
            else -> ""
        }

    private fun count(
        value: Int,
        unit: String,
    ): String = if (value == 1) "1 $unit" else "$value ${unit}s"

    private val POWER_OF_TEN = Regex("10\\*([0-9]+)")

    /** UCUM's micro prefix: a lower-case u that starts a unit symbol, never the U of enzyme units. */
    private val MICRO = Regex("(?<![A-Za-z])u(?=[A-Za-z\\[])")
    private val BRACKETS = Regex("[\\[\\]{}]")
    private val SUPERSCRIPTS = "0123456789".zip("⁰¹²³⁴⁵⁶⁷⁸⁹").toMap()
}

package com.labos.identity.internal.files

import com.labos.identity.Sex
import com.labos.identity.internal.domain.AadhaarNumberNotAllowed
import com.labos.identity.internal.domain.Abha
import com.labos.identity.internal.domain.AbhaAddress
import com.labos.identity.internal.domain.AbhaNumber
import com.labos.identity.internal.domain.Address
import com.labos.identity.internal.domain.AddressTooLong
import com.labos.identity.internal.domain.AgeUnit
import com.labos.identity.internal.domain.BirthDate
import com.labos.identity.internal.domain.BirthDateOutOfRange
import com.labos.identity.internal.domain.BirthInput
import com.labos.identity.internal.domain.Contact
import com.labos.identity.internal.domain.ContactRelationship
import com.labos.identity.internal.domain.EmailAddress
import com.labos.identity.internal.domain.FreeText
import com.labos.identity.internal.domain.LabReference
import com.labos.identity.internal.domain.MobileNumber
import com.labos.identity.internal.domain.PatientDetails
import com.labos.identity.internal.domain.PatientName
import com.labos.identity.internal.domain.Pincode
import com.labos.platform.CsvRead
import com.labos.platform.CsvTables
import com.labos.platform.EmailAddresses
import com.labos.platform.FieldError
import com.labos.platform.InvalidInput
import java.time.LocalDate
import java.time.format.DateTimeParseException
import java.util.Locale

/**
 * Reads a lab's patient list, exported from its own LIS (ADR-036): a header row, then one patient
 * per row with the lab reference the LIS gave them. Every row is checked as the registration form
 * is, and each problem is named by row and column, as [CsvTables.field] spells them.
 */
internal object PatientCsv {
    const val MAX_ROWS = 10_000

    /** A file wrong in one column is wrong in every row: the first problems say enough. */
    const val MAX_ERRORS = 100

    const val LAB_REFERENCE = "lab_reference"
    const val FULL_NAME = "full_name"
    const val SEX = "sex"
    const val DATE_OF_BIRTH = "date_of_birth"
    const val BIRTH_YEAR = "birth_year"
    const val AGE_YEARS = "age_years"
    const val MOBILE = "mobile"
    const val MOBILE_RELATIONSHIP = "mobile_relationship"
    const val ADDRESS = "address"
    const val PINCODE = "pincode"
    const val EMAIL = "email"
    const val ABHA_NUMBER = "abha_number"
    const val ABHA_ADDRESS = "abha_address"

    /** Not a column: a row needs exactly one of [BIRTH_COLUMNS], and its problem is named so. */
    const val BIRTH = "birth"

    val REQUIRED_COLUMNS = listOf(LAB_REFERENCE, FULL_NAME, SEX)
    val BIRTH_COLUMNS = listOf(DATE_OF_BIRTH, BIRTH_YEAR, AGE_YEARS)
    private val OPTIONAL_COLUMNS = BIRTH_COLUMNS + listOf(MOBILE, MOBILE_RELATIONSHIP, ADDRESS, PINCODE, EMAIL, ABHA_NUMBER, ABHA_ADDRESS)

    private val SEXES =
        Sex.entries.associateBy { it.code } + Sex.entries.associateBy { it.code.take(1) }

    /** The patients in [text], with ages taken as of [today], or the first problems in it. */
    fun read(
        text: String,
        today: LocalDate,
    ): CsvRead<PatientDetails> {
        // The parser finds no header in a blank file; the columns it needs say more than "unreadable".
        if (text.isBlank()) return CsvRead.Invalid(REQUIRED_COLUMNS.map { FieldError(it, "Required") })
        val rows =
            when (val read = CsvTables.read(text.reader(), REQUIRED_COLUMNS, OPTIONAL_COLUMNS)) {
                is CsvRead.Invalid -> return read
                is CsvRead.Rows -> read.rows
            }
        if (rows.isEmpty()) return CsvRead.Invalid(listOf(FieldError("rows", "NotEmpty")))
        if (rows.size > MAX_ROWS) return CsvRead.Invalid(listOf(FieldError("rows", "Size")))

        val errors = mutableListOf<FieldError>()
        val seen = HashSet<LabReference>()
        val patients = ArrayList<PatientDetails>(rows.size)
        for ((index, row) in rows.withIndex()) {
            val check = RowCheck(row, index + CsvTables.FIRST_DATA_ROW)
            check.details(today, seen)?.let(patients::add)
            errors += check.errors
            if (errors.size >= MAX_ERRORS) break
        }
        return if (errors.isEmpty()) CsvRead.Rows(patients) else CsvRead.Invalid(errors.take(MAX_ERRORS))
    }

    /** One row's checks: each cell on its own, so that every problem in the row is reported. */
    private class RowCheck(
        private val row: Map<String, String>,
        private val number: Int,
    ) {
        val errors = mutableListOf<FieldError>()

        fun details(
            today: LocalDate,
            seen: MutableSet<LabReference>,
        ): PatientDetails? {
            val reference = cell(LAB_REFERENCE, required = true, LabReference::of)
            if (reference != null && !seen.add(reference)) fail(LAB_REFERENCE, "Duplicate")
            val name = cell(FULL_NAME, required = true, PatientName::of)
            val sex = cell(SEX, required = true) { SEXES[it.lowercase(Locale.ROOT)] }
            val birthDate = birthDate(today)
            val mobile = cell(MOBILE, parse = MobileNumber::parse)
            val relationship =
                cell(MOBILE_RELATIONSHIP) { code -> ContactRelationship.entries.firstOrNull { it.code == code.lowercase(Locale.ROOT) } }
            val line = cell(ADDRESS, parse = ::addressLine)
            val pincode = cell(PINCODE, parse = Pincode::of)
            val email = cell(EMAIL) { entered -> EmailAddresses.parse(entered)?.let(EmailAddress::fromStored) }
            val abha = Abha(cell(ABHA_NUMBER, parse = AbhaNumber::of), cell(ABHA_ADDRESS, parse = AbhaAddress::of))
            if (errors.isNotEmpty()) return null
            // A required cell that gave nothing is a problem, so with none, each of them is here.
            return PatientDetails(
                name = checkNotNull(name),
                sex = checkNotNull(sex),
                birthDate = checkNotNull(birthDate),
                contacts = listOfNotNull(mobile?.let { Contact(it, relationship ?: ContactRelationship.SELF) }),
                address = Address(line, pincode).takeIf { line != null || pincode != null },
                labReference = checkNotNull(reference),
                email = email,
                abha = abha,
            )
        }

        /** Exactly one of the birth columns, read as the desk's date, year or age would be. */
        private fun birthDate(today: LocalDate): BirthDate? {
            val given = BIRTH_COLUMNS.filter { row.getValue(it).isNotEmpty() }
            if (given.size != 1) {
                fail(BIRTH, if (given.isEmpty()) "Required" else "OneOf")
                return null
            }
            return when (given.single()) {
                DATE_OF_BIRTH -> cell(DATE_OF_BIRTH) { text -> parseDate(text)?.let { BirthDate.of(BirthInput.OnDate(it), today) } }
                BIRTH_YEAR -> cell(BIRTH_YEAR) { text -> text.toIntOrNull()?.let { BirthDate.of(BirthInput.InYear(it), today) } }
                else -> cell(AGE_YEARS) { text -> text.toIntOrNull()?.let { BirthDate.of(BirthInput.AtAge(it, AgeUnit.YEARS), today) } }
            }
        }

        /**
         * The value [parse] reads from [column], or null when the cell is empty or wrong. A wrong
         * cell is a problem: "Format" when [parse] gives null or refuses it, unless the domain
         * says more.
         */
        private fun <T : Any> cell(
            column: String,
            required: Boolean = false,
            parse: (String) -> T?,
        ): T? {
            val value = row.getValue(column)
            if (value.isEmpty()) {
                if (required) fail(column, "Required")
                return null
            }
            val code =
                try {
                    return parse(value) ?: run {
                        fail(column, FORMAT)
                        null
                    }
                } catch (_: AadhaarNumberNotAllowed) {
                    "Aadhaar"
                } catch (_: BirthDateOutOfRange) {
                    "Range"
                } catch (_: AddressTooLong) {
                    "Size"
                } catch (_: InvalidInput) {
                    FORMAT
                }
            fail(column, code)
            return null
        }

        private fun fail(
            column: String,
            code: String,
        ) {
            errors += FieldError(CsvTables.field(number, column), code)
        }
    }

    private const val FORMAT = "Format"

    private fun parseDate(text: String): LocalDate? =
        try {
            LocalDate.parse(text)
        } catch (_: DateTimeParseException) {
            null
        }

    private fun addressLine(text: String): String {
        if (text.length > Address.MAX_LINE_LENGTH) throw AddressTooLong()
        FreeText.requireNoAadhaar(text)
        return text
    }
}

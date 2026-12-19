package com.labos.results.internal.files

import com.labos.catalog.TestVersionDetails
import com.labos.identity.PatientId
import com.labos.platform.CsvRead
import com.labos.platform.CsvTables
import com.labos.platform.FieldError
import com.labos.platform.IST
import com.labos.results.internal.domain.Flag
import com.labos.results.internal.domain.MigratedKey
import com.labos.results.internal.domain.MigratedValue
import com.labos.results.internal.domain.ResultRules
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.util.Locale

/** The patients and tests the rows of an import name, looked up once for the whole file. */
internal interface HistoryLookup {
    /** The patients with [references], by reference in capitals. */
    fun patients(references: Set<String>): Map<String, PatientId>

    /** The active version of each test with one of [codes], by code in capitals. */
    fun tests(codes: Set<String>): Map<String, TestVersionDetails>
}

/**
 * Reads a lab's earlier results, exported from its old LIS (ADR-093): a header row, then one
 * parameter's value per row. Each problem is named by row and column, as [CsvTables.field] spells
 * them, and a file with any problem gives none of its values.
 */
internal object HistoryCsv {
    const val MAX_ROWS = 20_000

    /** A file wrong in one column is wrong in every row: the first problems say enough. */
    const val MAX_ERRORS = 100
    const val MAX_VALUE = 100

    const val LAB_REFERENCE = "lab_reference"
    const val SOURCE_REFERENCE = "source_reference"
    const val COLLECTED_AT = "collected_at"
    const val TEST_CODE = "test_code"
    const val PARAMETER_CODE = "parameter_code"
    const val VALUE = "value"
    const val UNIT = "unit"
    const val FLAG = "flag"
    const val RANGE_LOW = "range_low"
    const val RANGE_HIGH = "range_high"

    val REQUIRED_COLUMNS = listOf(LAB_REFERENCE, SOURCE_REFERENCE, COLLECTED_AT, TEST_CODE, PARAMETER_CODE, VALUE)
    private val OPTIONAL_COLUMNS = listOf(UNIT, FLAG, RANGE_LOW, RANGE_HIGH)

    /** The earliest collection a lab migrates: nothing in an earlier system is older. */
    val EARLIEST: Instant = LocalDateTime.of(2000, 1, 1, 0, 0).atZone(IST).toInstant()

    private val SOURCE_REFERENCE_FORMAT = Regex("^[A-Za-z0-9/._-]{1,40}$")
    private val COLLECTED_AT_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm", Locale.ROOT)

    /** The flags an earlier system gives, by their codes and their letters. */
    private val FLAGS: Map<String, Flag> =
        listOf(Flag.NORMAL, Flag.LOW, Flag.HIGH, Flag.CRITICAL_LOW, Flag.CRITICAL_HIGH, Flag.ABNORMAL).associateBy { it.code } +
            mapOf("n" to Flag.NORMAL, "l" to Flag.LOW, "h" to Flag.HIGH, "a" to Flag.ABNORMAL)

    /** The values in [text], collected before [now], with their patients and tests found by [lookup]; or the first problems. */
    fun read(
        text: String,
        now: Instant,
        lookup: HistoryLookup,
    ): CsvRead<MigratedValue> {
        // The parser finds no header in a blank file; the columns it needs say more than "unreadable".
        if (text.isBlank()) return CsvRead.Invalid(REQUIRED_COLUMNS.map { FieldError(it, "Required") })
        val rows =
            when (val read = CsvTables.read(text.reader(), REQUIRED_COLUMNS, OPTIONAL_COLUMNS)) {
                is CsvRead.Invalid -> return read
                is CsvRead.Rows -> read.rows
            }
        if (rows.isEmpty()) return CsvRead.Invalid(listOf(FieldError("rows", "NotEmpty")))
        if (rows.size > MAX_ROWS) return CsvRead.Invalid(listOf(FieldError("rows", "Size")))

        val patients = lookup.patients(rows.mapTo(HashSet()) { it.getValue(LAB_REFERENCE).uppercase(Locale.ROOT) })
        val tests = lookup.tests(rows.mapTo(HashSet()) { it.getValue(TEST_CODE).uppercase(Locale.ROOT) })
        val errors = mutableListOf<FieldError>()
        val seen = HashSet<MigratedKey>()
        val values = ArrayList<MigratedValue>(rows.size)
        for ((index, row) in rows.withIndex()) {
            val check = RowCheck(row, index + CsvTables.FIRST_DATA_ROW)
            check.value(now, patients, tests)?.let { value ->
                if (seen.add(value.key)) values += value else check.fail(SOURCE_REFERENCE, "Duplicate")
            }
            errors += check.errors
            if (errors.size >= MAX_ERRORS) break
        }
        return if (errors.isEmpty()) CsvRead.Rows(values) else CsvRead.Invalid(errors.take(MAX_ERRORS))
    }

    /** One row's checks: each cell on its own, so that every problem in the row is reported. */
    private class RowCheck(
        private val row: Map<String, String>,
        private val number: Int,
    ) {
        val errors = mutableListOf<FieldError>()

        fun value(
            now: Instant,
            patients: Map<String, PatientId>,
            tests: Map<String, TestVersionDetails>,
        ): MigratedValue? {
            val patient = found(LAB_REFERENCE, patients)
            val source = required(SOURCE_REFERENCE)?.let(::sourceReference)
            val collectedAt = required(COLLECTED_AT)?.let { collectedAt(it, now) }
            val flag = optional(FLAG)?.let { FLAGS[it.lowercase(Locale.ROOT)] ?: fail(FLAG, "Format") }
            val test = found(TEST_CODE, tests)
            val parameter = required(PARAMETER_CODE)?.let { code -> test?.let { parameter(it, code) } }
            val reported = required(VALUE)?.let { value -> parameter?.let { reported(it, value) } }
            val measured = parameter?.let(::measured)
            if (errors.isNotEmpty()) return null
            // A required cell that gave nothing is a problem, so with none, each of them is here.
            return MigratedValue(
                patientId = checkNotNull(patient),
                testId = checkNotNull(test).testId,
                parameterCode = checkNotNull(parameter).code,
                sourceReference = checkNotNull(source),
                collectedAt = checkNotNull(collectedAt),
                reported = checkNotNull(reported),
                unit = parameter.unit,
                flag = flag,
                rangeLow = measured?.first,
                rangeHigh = measured?.second,
            )
        }

        fun fail(
            column: String,
            code: String,
        ): Nothing? {
            errors += FieldError(CsvTables.field(number, column), code)
            return null
        }

        /** In India's time, from 2000 and before the import. */
        private fun collectedAt(
            text: String,
            now: Instant,
        ): Instant? {
            val at =
                try {
                    LocalDateTime.parse(text, COLLECTED_AT_FORMAT).atZone(IST).toInstant()
                } catch (_: DateTimeParseException) {
                    return fail(COLLECTED_AT, "Format")
                }
            return if (at < EARLIEST || at >= now) fail(COLLECTED_AT, "Range") else at
        }

        /** The parameter of [test] with [code]; a narrative isn't migrated. */
        private fun parameter(
            test: TestVersionDetails,
            code: String,
        ): TestVersionDetails.Parameter? {
            val parameter =
                test.parameters.firstOrNull { it.code.equals(code, ignoreCase = true) } ?: return fail(PARAMETER_CODE, "Unknown")
            return if (parameter.narrative) fail(PARAMETER_CODE, "Narrative") else parameter
        }

        /**
         * The value as [parameter] reports it: a number in its unit, one of its answers as the list
         * spells it, or text of at most [MAX_VALUE] characters.
         */
        private fun reported(
            parameter: TestVersionDetails.Parameter,
            value: String,
        ): String? {
            if (value.length > MAX_VALUE || value.any(Char::isISOControl)) return fail(VALUE, "Size")
            val unit = optional(UNIT)
            return when {
                parameter.unit != null -> {
                    if (unit == null) {
                        fail(UNIT, "Required")
                    } else if (unit != parameter.unit) {
                        fail(UNIT, "Unit")
                    }
                    if (ResultRules.plainNumber(value) == null) fail(VALUE, "Format") else value
                }

                unit != null -> {
                    fail(UNIT, "Unit")
                }

                parameter.answers.isNotEmpty() -> {
                    parameter.answers.firstOrNull { it.label.equals(value, ignoreCase = true) }?.label ?: fail(VALUE, "NotInList")
                }

                else -> {
                    value
                }
            }
        }

        /** The range limits, which only a parameter with a unit has; low is no more than high. */
        private fun measured(parameter: TestVersionDetails.Parameter): Pair<BigDecimal?, BigDecimal?>? {
            val low = optional(RANGE_LOW)?.let { limit(RANGE_LOW, it, parameter) }
            val high = optional(RANGE_HIGH)?.let { limit(RANGE_HIGH, it, parameter) }
            if (low != null && high != null && low > high) fail(RANGE_HIGH, "Range")
            return (low to high).takeIf { low != null || high != null }
        }

        private fun limit(
            column: String,
            text: String,
            parameter: TestVersionDetails.Parameter,
        ): BigDecimal? =
            when {
                parameter.unit == null -> fail(column, "Unit")
                else -> ResultRules.plainNumber(text) ?: fail(column, "Format")
            }

        /** What [column] names among [known], by its value in capitals. */
        private fun <T : Any> found(
            column: String,
            known: Map<String, T>,
        ): T? = required(column)?.let { known[it.uppercase(Locale.ROOT)] ?: fail(column, "Unknown") }

        private fun sourceReference(text: String): String? =
            if (SOURCE_REFERENCE_FORMAT.matches(
                    text,
                )
            ) {
                text
            } else {
                fail(SOURCE_REFERENCE, "Format")
            }

        private fun required(column: String): String? = row.getValue(column).ifEmpty { fail(column, "Required") }

        private fun optional(column: String): String? = row.getValue(column).ifEmpty { null }
    }
}

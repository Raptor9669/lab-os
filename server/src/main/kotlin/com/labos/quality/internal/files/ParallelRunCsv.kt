package com.labos.quality.internal.files

import com.labos.platform.CsvRead
import com.labos.platform.CsvTables
import com.labos.platform.FieldError
import com.labos.quality.internal.domain.EarlierValue
import java.math.BigDecimal
import java.util.Locale

/**
 * Reads the old LIS's export for a parallel-run comparison (ADR-094): a header row, then one
 * parameter's value per row, naming the sample by Lab OS's sample ID and the test and parameter by
 * Lab OS's codes. Each problem is named by row and column, as [CsvTables.field] spells them.
 */
internal object ParallelRunCsv {
    const val MAX_ROWS = 20_000

    /** A file wrong in one column is wrong in every row: the first problems say enough. */
    const val MAX_ERRORS = 100
    const val MAX_VALUE = 200
    const val MAX_CODE = 40

    const val SAMPLE_ID = "sample_id"
    const val TEST_CODE = "test_code"
    const val PARAMETER_CODE = "parameter_code"
    const val VALUE = "value"
    const val UNIT = "unit"
    const val FLAG = "flag"
    const val RANGE_LOW = "range_low"
    const val RANGE_HIGH = "range_high"

    val REQUIRED_COLUMNS = listOf(SAMPLE_ID, TEST_CODE, PARAMETER_CODE, VALUE)
    private val OPTIONAL_COLUMNS = listOf(UNIT, FLAG, RANGE_LOW, RANGE_HIGH)

    private val SAMPLE_ID_FORMAT = Regex("^[0-9]{10}$")
    private val CODE_FORMAT = Regex("^[A-Za-z0-9._-]{1,$MAX_CODE}$")
    private val NUMBER = Regex("""^[+-]?(\d+(\.\d*)?|\.\d+)$""")

    /** The flags an earlier system gives, by their codes and their letters, as ADR-093 takes them. */
    private val FLAGS: Map<String, String> =
        listOf("normal", "low", "high", "critical-low", "critical-high", "abnormal").associateWith { it } +
            mapOf("n" to "normal", "l" to "low", "h" to "high", "a" to "abnormal")

    /** The values in [text], or the first problems in it. */
    fun read(text: String): CsvRead<EarlierValue> {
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
        val seen = HashSet<Triple<String, String, String>>()
        val values = ArrayList<EarlierValue>(rows.size)
        for ((index, row) in rows.withIndex()) {
            val check = RowCheck(row, index + CsvTables.FIRST_DATA_ROW)
            check.value()?.let { value ->
                if (seen.add(
                        Triple(value.sampleId, value.testCode, value.parameterCode),
                    )
                ) {
                    values += value
                } else {
                    check.fail(PARAMETER_CODE, "Duplicate")
                }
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

        fun value(): EarlierValue? {
            val sampleId = matching(SAMPLE_ID, SAMPLE_ID_FORMAT)
            val testCode = matching(TEST_CODE, CODE_FORMAT)
            val parameterCode = matching(PARAMETER_CODE, CODE_FORMAT)
            val value = required(VALUE)?.let { text(VALUE, it, MAX_VALUE) }
            val unit = optional(UNIT)?.let { text(UNIT, it, MAX_CODE) }
            val flag = optional(FLAG)?.let { FLAGS[it.lowercase(Locale.ROOT)] ?: fail(FLAG, "Format") }
            val low = optional(RANGE_LOW)?.let { limit(RANGE_LOW, it) }
            val high = optional(RANGE_HIGH)?.let { limit(RANGE_HIGH, it) }
            if (low != null && high != null && low > high) fail(RANGE_HIGH, "Range")
            if (errors.isNotEmpty()) return null
            // A required cell that gave nothing is a problem, so with none, each of them is here.
            return EarlierValue(
                sampleId = checkNotNull(sampleId),
                testCode = checkNotNull(testCode).uppercase(Locale.ROOT),
                parameterCode = checkNotNull(parameterCode).uppercase(Locale.ROOT),
                value = checkNotNull(value),
                unit = unit,
                flag = flag,
                rangeLow = low,
                rangeHigh = high,
            )
        }

        fun fail(
            column: String,
            code: String,
        ): Nothing? {
            errors += FieldError(CsvTables.field(number, column), code)
            return null
        }

        /** [column]'s required cell, in [format]. */
        private fun matching(
            column: String,
            format: Regex,
        ): String? = required(column)?.let { if (format.matches(it)) it else fail(column, "Format") }

        /** [cell] of [column], at most [max] characters and with no control characters. */
        private fun text(
            column: String,
            cell: String,
            max: Int,
        ): String? = if (cell.length > max || cell.any(Char::isISOControl)) fail(column, "Size") else cell

        private fun limit(
            column: String,
            text: String,
        ): BigDecimal? = if (NUMBER.matches(text)) BigDecimal(text) else fail(column, "Format")

        private fun required(column: String): String? = row.getValue(column).ifEmpty { fail(column, "Required") }

        private fun optional(column: String): String? = row.getValue(column).ifEmpty { null }
    }
}

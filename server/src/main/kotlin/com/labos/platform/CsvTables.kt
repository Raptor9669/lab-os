package com.labos.platform

import tools.jackson.core.JacksonException
import tools.jackson.dataformat.csv.CsvMapper
import tools.jackson.dataformat.csv.CsvParser
import tools.jackson.dataformat.csv.CsvReadFeature
import tools.jackson.dataformat.csv.CsvSchema
import java.io.Reader

/** What reading a CSV file gave: its rows, or each row and column that is wrong. */
sealed interface CsvRead<out T> {
    data class Rows<T>(
        val rows: List<T>,
    ) : CsvRead<T>

    /** Fields are `rows[N].column`, counting the header as row 1; or a missing column; or `file`. */
    data class Invalid(
        val errors: List<FieldError>,
    ) : CsvRead<Nothing>
}

/**
 * Reads the CSV files labs and our own team give the server: a header row, then one row per
 * record. Columns are found by their header, so their order doesn't matter and extra ones are
 * ignored. Each module checks the values; problems name the row and column, the way
 * [field] spells them, so that a person can find them in the file.
 */
object CsvTables {
    /** The first row after the header, counting the header as row 1, as spreadsheets do. */
    const val FIRST_DATA_ROW = 2

    private val mapper: CsvMapper = CsvMapper.builder().enable(CsvReadFeature.TRIM_SPACES).build()
    private val withHeader: CsvSchema = CsvSchema.emptySchema().withHeader()

    /**
     * The rows of [reader], each with every one of [required] and [optional]: a cell left empty,
     * or a column the file doesn't have, is "". Invalid when the file can't be read as CSV or
     * lacks a [required] column.
     */
    fun read(
        reader: Reader,
        required: List<String>,
        optional: List<String> = emptyList(),
    ): CsvRead<Map<String, String>> {
        val (header, rows) =
            try {
                mapper.readerFor(Map::class.java).with(withHeader).readValues<Map<String, String>>(reader).use { values ->
                    val rows = values.readAll()
                    (values.parser() as CsvParser).schema.map { it.name }.toSet() to rows
                }
            } catch (_: JacksonException) {
                return CsvRead.Invalid(listOf(FieldError("file", "Unreadable")))
            }
        val missing = required.filter { it !in header }
        if (missing.isNotEmpty()) return CsvRead.Invalid(missing.map { FieldError(it, "Required") })
        val columns = required + optional
        return CsvRead.Rows(rows.map { row -> columns.associateWith { row[it].orEmpty() } })
    }

    /** The field that names [column] of the [row]th row, counting the header as row 1. */
    fun field(
        row: Int,
        column: String,
    ): String = "rows[$row].$column"

    /** Every repeat of a value of [column] after its first row. A blank value is not a repeat. */
    fun duplicates(
        values: List<String>,
        column: String,
    ): List<FieldError> =
        values
            .withIndex()
            .filter { it.value.isNotEmpty() }
            .groupBy({ it.value }, { it.index })
            .filterValues { it.size > 1 }
            .values
            .flatMap { indexes -> indexes.drop(1).map { FieldError(field(it + FIRST_DATA_ROW, column), "Duplicate") } }
}

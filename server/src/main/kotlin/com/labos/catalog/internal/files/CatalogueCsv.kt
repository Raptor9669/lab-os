package com.labos.catalog.internal.files

import com.labos.catalog.internal.domain.BaseTest
import com.labos.catalog.internal.domain.TestMapping
import com.labos.platform.FieldError
import tools.jackson.core.JacksonException
import tools.jackson.dataformat.csv.CsvMapper
import tools.jackson.dataformat.csv.CsvParser
import tools.jackson.dataformat.csv.CsvReadFeature
import tools.jackson.dataformat.csv.CsvSchema
import java.io.Reader
import java.time.LocalDate
import java.time.format.DateTimeParseException

/** What reading a CSV file gave: its rows, or each row and column that is wrong. */
internal sealed interface CsvRead<out T> {
    data class Rows<T>(
        val rows: List<T>,
    ) : CsvRead<T>

    /** Fields are `rows[N].column`, counting the header as row 1; or a missing column; or `file`. */
    data class Invalid(
        val errors: List<FieldError>,
    ) : CsvRead<Nothing>
}

/** One row of a lab's test list. */
internal data class TestListRow(
    val code: String,
    val name: String,
)

/**
 * Reads the catalogue's CSV files (implementation guide §22.9): the base catalogue and labs' test
 * lists. Columns are found by their header, so their order doesn't matter and extra ones are
 * ignored; every row is checked, and every problem is reported, by row and column.
 */
internal object CatalogueCsv {
    private val mapper: CsvMapper = CsvMapper.builder().enable(CsvReadFeature.TRIM_SPACES).build()
    private val withHeader: CsvSchema = CsvSchema.emptySchema().withHeader()
    private const val FIRST_DATA_ROW = 2

    val BASE_COLUMNS =
        listOf(
            "code",
            "release",
            "name",
            "loinc",
            "ucum_unit",
            "specimen_snomed",
            "specimen_name",
            "methods",
            "synonyms",
            "source",
            "approved_by",
            "approved_on",
        )
    val TEST_LIST_COLUMNS = listOf("code", "name")

    fun readBaseCatalogue(reader: Reader): CsvRead<BaseTest> {
        val rows =
            when (val read = rowsOf(reader, BASE_COLUMNS)) {
                is CsvRead.Invalid -> return read
                is CsvRead.Rows -> read.rows
            }
        val errors = mutableListOf<FieldError>()
        val tests =
            rows.mapIndexedNotNull { index, row ->
                val number = index + FIRST_DATA_ROW
                val approvedOn =
                    try {
                        LocalDate.parse(row.getValue("approved_on"))
                    } catch (_: DateTimeParseException) {
                        errors += FieldError(field(number, "approved_on"), "Format")
                        null
                    }
                approvedOn?.let { baseTest(row, it) }?.also { test ->
                    errors += test.problems().map { (column, code) -> FieldError(field(number, column), code) }
                }
            }
        errors += duplicates(rows.map { it.getValue("code") }, "code")
        return if (errors.isEmpty()) CsvRead.Rows(tests) else CsvRead.Invalid(errors)
    }

    fun readTestList(text: String): CsvRead<TestListRow> {
        // The parser finds no header in a blank file; the columns it needs say more than "unreadable".
        if (text.isBlank()) return CsvRead.Invalid(TEST_LIST_COLUMNS.map { FieldError(it, "Required") })
        val rows =
            when (val read = rowsOf(text.reader(), TEST_LIST_COLUMNS)) {
                is CsvRead.Invalid -> return read
                is CsvRead.Rows -> read.rows.map { TestListRow(it.getValue("code"), it.getValue("name")) }
            }
        if (rows.isEmpty()) return CsvRead.Invalid(listOf(FieldError("rows", "NotEmpty")))
        val errors =
            rows.flatMapIndexed { index, row ->
                val number = index + FIRST_DATA_ROW
                listOfNotNull(
                    FieldError(field(number, "code"), "Size").takeIf { row.code.isEmpty() || row.code.length > TestMapping.MAX_CODE },
                    FieldError(field(number, "name"), "Size").takeIf { row.name.isEmpty() || row.name.length > TestMapping.MAX_NAME },
                )
            } + duplicates(rows.map { it.code }, "code")
        return if (errors.isEmpty()) CsvRead.Rows(rows) else CsvRead.Invalid(errors)
    }

    private fun rowsOf(
        reader: Reader,
        columns: List<String>,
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
        val missing = columns.filter { it !in header }
        if (missing.isNotEmpty()) return CsvRead.Invalid(missing.map { FieldError(it, "Required") })
        return CsvRead.Rows(rows.map { row -> columns.associateWith { row[it].orEmpty() } })
    }

    private fun baseTest(
        row: Map<String, String>,
        approvedOn: LocalDate,
    ) = BaseTest(
        code = row.getValue("code"),
        release = row.getValue("release"),
        name = row.getValue("name"),
        loinc = row.getValue("loinc"),
        unit = row.getValue("ucum_unit").ifEmpty { null },
        specimenCode = row.getValue("specimen_snomed"),
        specimenName = row.getValue("specimen_name"),
        methods = splitList(row.getValue("methods")),
        synonyms = splitList(row.getValue("synonyms")),
        source = row.getValue("source"),
        approvedBy = row.getValue("approved_by"),
        approvedOn = approvedOn,
    )

    private fun splitList(value: String): List<String> = value.split('|').map { it.trim() }.filter { it.isNotEmpty() }

    /** Every repeat of a code after its first row. A blank code is reported as blank, not as a repeat. */
    private fun duplicates(
        codes: List<String>,
        column: String,
    ): List<FieldError> =
        codes
            .withIndex()
            .filter { it.value.isNotEmpty() }
            .groupBy({ it.value }, { it.index })
            .filterValues { it.size > 1 }
            .values
            .flatMap { indexes -> indexes.drop(1).map { FieldError(field(it + FIRST_DATA_ROW, column), "Duplicate") } }

    private fun field(
        row: Int,
        column: String,
    ) = "rows[$row].$column"
}

package com.labos.catalog.internal.files

import com.labos.catalog.internal.domain.BaseTest
import com.labos.catalog.internal.domain.TestMapping
import com.labos.platform.CsvRead
import com.labos.platform.CsvTables
import com.labos.platform.CsvTables.FIRST_DATA_ROW
import com.labos.platform.CsvTables.duplicates
import com.labos.platform.CsvTables.field
import com.labos.platform.FieldError
import java.io.Reader
import java.time.LocalDate
import java.time.format.DateTimeParseException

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
            when (val read = CsvTables.read(reader, BASE_COLUMNS)) {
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
            when (val read = CsvTables.read(text.reader(), TEST_LIST_COLUMNS)) {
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
}

package com.labos.catalog.internal.files

import com.labos.catalog.internal.domain.BaseTest
import com.labos.platform.CsvRead
import com.labos.platform.FieldError
import com.labos.testkit.Verifies
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldNotBeEmpty
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import org.junit.jupiter.api.Test
import java.io.File

class CatalogueCsvTest {
    private val header = CatalogueCsv.BASE_COLUMNS.joinToString(",")
    private val haemoglobin =
        "HB,2026.12.1,Haemoglobin,718-7,g/dL,119297000,Blood specimen,Photometry,Hb|Hemoglobin,LOINC 2.81,Dr Test,2026-12-14"

    @Test
    @Verifies("REQ-CATL-001")
    fun `a base catalogue row gives every code, the source and the approval`() {
        val test = baseCatalogue(header, haemoglobin).rows().single()

        test.loinc shouldBe "718-7"
        test.unit shouldBe "g/dL"
        test.synonyms shouldContainExactly listOf("Hb", "Hemoglobin")
        test.approvedBy shouldBe "Dr Test"
    }

    @Test
    @Verifies("REQ-CATL-001")
    fun `a base catalogue with a bad row is refused, naming each row and column`() {
        val unapproved = haemoglobin.replace("Dr Test,", ",").replace("HB,", "HB2,")
        val wrongCodes = haemoglobin.replace("718-7", "718-6").replace("119297000", "119297001").replace("HB,", "HB3,")
        val badDate = haemoglobin.replace("2026-12-14", "14-12-2026").replace("HB,", "HB4,")

        baseCatalogue(header, haemoglobin, unapproved, wrongCodes, badDate, haemoglobin).errors() shouldContainExactly
            listOf(
                FieldError("rows[3].approved_by", "NotBlank"),
                FieldError("rows[4].loinc", "CheckDigit"),
                FieldError("rows[4].specimen_snomed", "CheckDigit"),
                FieldError("rows[5].approved_on", "Format"),
                FieldError("rows[6].code", "Duplicate"),
            )
    }

    @Test
    @Verifies("REQ-CATL-001")
    fun `the shipped base catalogue, and the local demo one, are valid`() {
        File(SHIPPED).reader().use(CatalogueCsv::readBaseCatalogue).shouldBeInstanceOf<CsvRead.Rows<*>>()
        File(DEMO).reader().use(CatalogueCsv::readBaseCatalogue).rows().shouldNotBeEmpty()
    }

    @Test
    @Verifies("REQ-CATL-002")
    fun `a test list needs a code and a name, in any column order, with quotes around commas`() {
        val csv =
            """
            name,department,code
            "Glucose, fasting",Biochemistry,FBS1
            Haemoglobin,Haematology, HB01
            """.trimIndent()

        CatalogueCsv.readTestList(csv).rows() shouldContainExactly
            listOf(TestListRow("FBS1", "Glucose, fasting"), TestListRow("HB01", "Haemoglobin"))
    }

    @Test
    @Verifies("REQ-CATL-002")
    fun `a test list with a bad row is refused whole, naming each row and column`() {
        val tooLong = "x".repeat(201)
        val csv =
            """
            code,name
            HB01,Haemoglobin
            ,Glucose
            TSH1,$tooLong
            HB01,Hb
            ,Urea
            """.trimIndent()

        CatalogueCsv.readTestList(csv).errors() shouldContainExactly
            listOf(
                FieldError("rows[3].code", "Size"),
                FieldError("rows[4].name", "Size"),
                FieldError("rows[6].code", "Size"),
                FieldError("rows[5].code", "Duplicate"),
            )
    }

    @Test
    @Verifies("REQ-CATL-002")
    fun `a test list without its columns, rows or quotes closed is refused`() {
        CatalogueCsv.readTestList(lines("test,name", "HB01,Haemoglobin")).errors() shouldContainExactly
            listOf(FieldError("code", "Required"))
        CatalogueCsv.readTestList("test,name").errors() shouldContainExactly listOf(FieldError("code", "Required"))
        CatalogueCsv.readTestList("").errors() shouldContainExactly listOf(FieldError("code", "Required"), FieldError("name", "Required"))
        CatalogueCsv.readTestList("code,name").errors() shouldContainExactly listOf(FieldError("rows", "NotEmpty"))
        CatalogueCsv.readTestList(lines("code,name", "\"HB01,Haemoglobin")).errors() shouldContainExactly
            listOf(FieldError("file", "Unreadable"))
    }

    @Test
    @Verifies("REQ-CATL-002")
    fun `extra columns are ignored`() {
        CatalogueCsv.readTestList(lines("code,name,price", "HB01,Haemoglobin,150")).rows() shouldContainExactly
            listOf(TestListRow("HB01", "Haemoglobin"))
    }

    private fun baseCatalogue(vararg lines: String): CsvRead<BaseTest> = CatalogueCsv.readBaseCatalogue(lines(*lines).reader())

    private fun lines(vararg lines: String): String = lines.joinToString(separator = "\n", postfix = "\n")

    private fun <T> CsvRead<T>.rows(): List<T> = shouldBeInstanceOf<CsvRead.Rows<T>>().rows

    private fun CsvRead<*>.errors(): List<FieldError> = shouldBeInstanceOf<CsvRead.Invalid>().errors

    private companion object {
        /** Gradle runs the tests in the server's project directory. */
        const val SHIPPED = "../catalog/base/tests.csv"
        const val DEMO = "../tools/dev/demo-base-catalogue.csv"
    }
}

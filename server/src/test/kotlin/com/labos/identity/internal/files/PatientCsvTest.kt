package com.labos.identity.internal.files

import com.labos.identity.Sex
import com.labos.identity.internal.domain.BirthDatePrecision
import com.labos.identity.internal.domain.ContactRelationship
import com.labos.identity.internal.domain.LabReference
import com.labos.identity.internal.domain.PatientDetails
import com.labos.identity.internal.domain.Verhoeff
import com.labos.platform.CsvRead
import com.labos.platform.FieldError
import com.labos.testkit.Verifies
import com.labos.testkit.synthetic.SyntheticPeople
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import org.junit.jupiter.api.Test
import java.time.LocalDate

@Verifies("REQ-IDEN-010")
class PatientCsvTest {
    private val today = LocalDate.of(2027, 3, 1)
    private val people = SyntheticPeople().people().take(4).toList()
    private val names = people.map { it.latinName.full }

    @Test
    fun `each row is a patient with the lab reference its LIS gave them`() {
        val patients =
            read(
                "lab_reference,full_name,sex,date_of_birth,birth_year,age_years,mobile,mobile_relationship,address,pincode,abha_number",
                "lab-0001,${names[0]},F,1980-05-17,,,+91 98000 00001,parent,12 Fixture Road,411001,12-3456-7890-1234",
                "LAB-0002,${names[1]},male,,1975,,,,,,",
                "LAB-0003,${names[2]},o,,,34,9800000003,,,,",
            ).rows()

        patients.map { it.labReference } shouldContainExactly listOf("LAB-0001", "LAB-0002", "LAB-0003").map(LabReference::of)
        patients.map { it.sex } shouldContainExactly listOf(Sex.FEMALE, Sex.MALE, Sex.OTHER)
        patients[0].birthDate.precision shouldBe BirthDatePrecision.EXACT
        patients[0].contacts.single().relationship shouldBe ContactRelationship.PARENT
        patients[0].contacts.single().mobile.digits shouldBe "9800000001"
        patients[0].address?.pincode?.value shouldBe "411001"
        patients[0].abha.number?.digits shouldBe "12345678901234"
        patients[1].birthDate.precision shouldBe BirthDatePrecision.YEAR
        patients[1].contacts shouldBe emptyList()
        patients[1].address shouldBe null
        // An age is as of the day of the import, as at the desk; a number with no relationship is the patient's own.
        patients[2].birthDate.date shouldBe today.minusYears(34)
        patients[2].birthDate.precision shouldBe BirthDatePrecision.ESTIMATED
        patients[2].contacts.single().relationship shouldBe ContactRelationship.SELF
    }

    @Test
    fun `columns are found by their header, in any order, and others are ignored`() {
        val patients = read("age_years,ward,sex,full_name,lab_reference", "40,B2,F,${names[0]},LAB-0001").rows()

        patients.single().name.asEntered shouldBe names[0]
        read("full_name,age_years", "${names[0]},40").errors() shouldContainExactly
            listOf(FieldError("lab_reference", "Required"), FieldError("sex", "Required"))
        read("").errors() shouldContainExactly listOf("lab_reference", "full_name", "sex").map { FieldError(it, "Required") }
        read("lab_reference,full_name,sex,age_years").errors() shouldContainExactly listOf(FieldError("rows", "NotEmpty"))
    }

    @Test
    fun `every problem is named by its row and column, counting the header as row 1, and nothing is read`() {
        val aadhaar = "23456789012".let { it + Verhoeff.checkDigit(it) }

        read(
            "lab_reference,full_name,sex,date_of_birth,birth_year,age_years,mobile,mobile_relationship,address,pincode",
            "LAB-0001,${names[0]},F,1980-05-17,,,,,,",
            "lab 2,${names[1]}7,X,,,,12345,,,0110",
            "LAB-0003,${names[2]},M,17/05/1980,1980,,,,,",
            "LAB-0004,${names[3]},M,,1700,,,cousin,$aadhaar,",
            "lab-0001,,,,,151,,,${"x".repeat(501)},",
        ).errors() shouldContainExactly
            listOf(
                FieldError("rows[3].lab_reference", "Format"),
                FieldError("rows[3].full_name", "Format"),
                FieldError("rows[3].sex", "Format"),
                FieldError("rows[3].birth", "Required"),
                FieldError("rows[3].mobile", "Format"),
                FieldError("rows[3].pincode", "Format"),
                FieldError("rows[4].birth", "OneOf"),
                FieldError("rows[5].birth_year", "Range"),
                FieldError("rows[5].mobile_relationship", "Format"),
                FieldError("rows[5].address", "Aadhaar"),
                // The same reference in another case is the same patient.
                FieldError("rows[6].lab_reference", "Duplicate"),
                FieldError("rows[6].full_name", "Required"),
                FieldError("rows[6].sex", "Required"),
                FieldError("rows[6].age_years", "Range"),
                FieldError("rows[6].address", "Size"),
            )
    }

    @Test
    fun `a file wrong in every row lists its first problems only`() {
        val rows = (1..PatientCsv.MAX_ERRORS * 2).map { "LAB-$it,${names[0]},F,not-a-date" }

        read("lab_reference,full_name,sex,date_of_birth", *rows.toTypedArray()).errors() shouldHaveSize PatientCsv.MAX_ERRORS
    }

    @Test
    fun `a file has at most ten thousand patients`() {
        val rows = (1..PatientCsv.MAX_ROWS + 1).map { "LAB-$it,${names[0]},F,40" }

        read("lab_reference,full_name,sex,age_years", *rows.toTypedArray()).errors() shouldContainExactly
            listOf(FieldError("rows", "Size"))
    }

    private fun read(vararg lines: String): CsvRead<PatientDetails> = PatientCsv.read(lines.joinToString("\n"), today)

    private fun <T> CsvRead<T>.rows(): List<T> = shouldBeInstanceOf<CsvRead.Rows<T>>().rows

    private fun CsvRead<*>.errors(): List<FieldError> = shouldBeInstanceOf<CsvRead.Invalid>().errors
}

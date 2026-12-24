package com.labos.identity.internal.domain

import com.labos.identity.BornBetween
import com.labos.identity.Sex
import com.labos.testkit.Verifies
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldNotContain
import org.junit.jupiter.api.Test
import java.time.LocalDate

class PatientDetailsTest {
    private val today = LocalDate.of(2026, 12, 14)

    private fun form(
        name: String = "Rahul Sharma",
        birth: BirthInput = BirthInput.AtAge(45, AgeUnit.YEARS),
        contacts: List<PatientForm.ContactForm> = emptyList(),
        addressLine: String? = null,
        pincode: String? = null,
    ) = PatientForm(name, Sex.MALE, birth, contacts, addressLine, pincode)

    @Test
    fun `names keep what was entered, in any script, with single spaces`() {
        val name = PatientName.of("  राहुल   शर्मा ")

        name.asEntered shouldBe "राहुल शर्मा"
        name.script shouldBe "Deva"
        name.latin shouldBe "rahul sarma"
        PatientName.of("Savitri").asEntered shouldBe "Savitri"
        PatientName.of("R. K. D'Souza-Rao").asEntered shouldBe "R. K. D'Souza-Rao"
        PatientName.of("B/O Fixture Devi").asEntered shouldBe "B/O Fixture Devi"
    }

    @Test
    fun `initials show a patient whose name the page mustn't, in their own script`() {
        PatientName.of("Rahul Kumar Sharma").initials shouldBe "R. K. S."
        PatientName.of("राहुल शर्मा").initials shouldBe "रा. श."
        PatientName.of("Asha D'Souza-Rao").initials shouldBe "A. D."
        PatientName.of("R. K. Sharma").initials shouldBe "R. K. S."
        PatientName.of("anil b c d e").initials shouldBe "A. B. C. D."
    }

    @Test
    @Verifies("REQ-IDEN-004")
    fun `names can't contain digits, so no number hides in one`() {
        listOf("Rahul 2", "", " ", "-Rahul", "Rahul@Sharma", "B/", "B/O/Devi", "x".repeat(PatientName.MAX_LENGTH + 1)).forEach {
            shouldThrow<InvalidPatientName> { PatientName.of(it) }
        }
    }

    @Test
    @Verifies("REQ-IDEN-006")
    fun `a birth date is exact, a year, or estimated from an age, and says which`() {
        BirthDate.of(BirthInput.OnDate(LocalDate.of(1981, 3, 2)), today) shouldBe
            BirthDate(LocalDate.of(1981, 3, 2), BirthDatePrecision.EXACT)
        BirthDate.of(BirthInput.InYear(1981), today) shouldBe BirthDate(LocalDate.of(1981, 7, 1), BirthDatePrecision.YEAR)
        BirthDate.of(BirthInput.AtAge(45, AgeUnit.YEARS), today) shouldBe
            BirthDate(LocalDate.of(1981, 12, 14), BirthDatePrecision.ESTIMATED)
        BirthDate.of(BirthInput.AtAge(8, AgeUnit.MONTHS), today) shouldBe
            BirthDate(LocalDate.of(2026, 4, 14), BirthDatePrecision.ESTIMATED_MONTHS)
        BirthDate.of(BirthInput.AtAge(12, AgeUnit.DAYS), today) shouldBe
            BirthDate(LocalDate.of(2026, 12, 2), BirthDatePrecision.ESTIMATED_DAYS)
    }

    @Test
    @Verifies("REQ-RSLT-029")
    fun `the days someone may have been born on follow from what they gave`() {
        fun between(input: BirthInput) = BirthDate.of(input, today).between

        between(BirthInput.OnDate(LocalDate.of(1981, 3, 2))) shouldBe BornBetween.on(LocalDate.of(1981, 3, 2))
        between(BirthInput.InYear(1981)) shouldBe BornBetween(LocalDate.of(1981, 1, 1), LocalDate.of(1981, 12, 31))
        // Someone who is 45 turned 45 today at the latest, and turns 46 tomorrow at the earliest.
        between(BirthInput.AtAge(45, AgeUnit.YEARS)) shouldBe BornBetween(LocalDate.of(1980, 12, 15), LocalDate.of(1981, 12, 14))
        between(BirthInput.AtAge(8, AgeUnit.MONTHS)) shouldBe BornBetween(LocalDate.of(2026, 3, 15), LocalDate.of(2026, 4, 14))
        between(BirthInput.AtAge(12, AgeUnit.DAYS)) shouldBe BornBetween.on(LocalDate.of(2026, 12, 2))
    }

    @Test
    @Verifies("REQ-IDEN-006")
    fun `a baby born this year before July gets today, not a date in the future`() {
        val february = LocalDate.of(2026, 2, 10)

        BirthDate.of(BirthInput.InYear(2026), february) shouldBe BirthDate(february, BirthDatePrecision.YEAR)
    }

    @Test
    fun `birth dates are today or earlier, and at most 150 years ago`() {
        val outOfRange =
            listOf(
                BirthInput.OnDate(today.plusDays(1)),
                BirthInput.OnDate(today.minusYears(150).minusDays(1)),
                BirthInput.InYear(2027),
                BirthInput.InYear(1700),
                BirthInput.AtAge(151, AgeUnit.YEARS),
                BirthInput.AtAge(-1, AgeUnit.DAYS),
                BirthInput.AtAge(Int.MAX_VALUE, AgeUnit.MONTHS),
            )

        outOfRange.forEach { shouldThrow<BirthDateOutOfRange> { BirthDate.of(it, today) } }
    }

    @Test
    fun `an age is whole years, months and days`() {
        BirthDate(LocalDate.of(1981, 3, 2), BirthDatePrecision.EXACT).ageOn(today) shouldBe Age(45, 9, 12)
        BirthDate(LocalDate.of(2026, 12, 2), BirthDatePrecision.ESTIMATED).ageOn(today) shouldBe Age(0, 0, 12)
    }

    @Test
    fun `a mobile number is ten digits from 6 to 9, written with or without the country code`() {
        listOf("9876543210", "+91 98765 43210", "+919876543210", "0091 9876543210", "919876543210", "09876543210", "98765-43210")
            .forEach { MobileNumber.of(it).digits shouldBe "9876543210" }
        listOf("5876543210", "987654321", "98765432101", "abcdefghij", "+1 9876543210").forEach {
            shouldThrow<InvalidMobileNumber> { MobileNumber.of(it) }
        }
    }

    @Test
    fun `a mobile number never prints in full`() {
        MobileNumber.of("9876543210").toString() shouldNotContain "98765"
        MobileNumber.of("9876543210").lastFour shouldBe "3210"
    }

    @Test
    @Verifies("REQ-IDEN-003")
    fun `each number is given once per patient, with whose it is`() {
        val contacts =
            listOf(
                PatientForm.ContactForm("9876543210", ContactRelationship.SELF),
                PatientForm.ContactForm("+91 98765 43210", ContactRelationship.SPOUSE),
            )

        shouldThrow<DuplicateContact> { form(contacts = contacts).toDetails(today) }
    }

    @Test
    fun `the address is optional, its line is trimmed, and its pincode checked`() {
        form().toDetails(today).address shouldBe null
        form(addressLine = "  12 MG Road  ", pincode = "122001").toDetails(today).address?.line shouldBe "12 MG Road"
        shouldThrow<InvalidPincode> { form(pincode = "022001").toDetails(today) }
        shouldThrow<AddressTooLong> { form(addressLine = "x".repeat(Address.MAX_LINE_LENGTH + 1)).toDetails(today) }
    }

    @Test
    @Verifies("REQ-IDEN-004")
    fun `an Aadhaar number in the address is refused, written any way`() {
        val aadhaar = verhoeffValid("23456789012")
        val written =
            listOf(
                aadhaar,
                "${aadhaar.substring(0, 4)} ${aadhaar.substring(4, 8)} ${aadhaar.substring(8)}",
                aadhaar.chunked(4).joinToString("-"),
            )

        written.forEach { shouldThrow<AadhaarNumberNotAllowed> { form(addressLine = "House 4, Aadhaar $it").toDetails(today) } }
    }

    @Test
    @Verifies("REQ-IDEN-004")
    fun `other 12-digit numbers in the address are not mistaken for Aadhaar`() {
        val aadhaar = verhoeffValid("23456789012")
        val wrongCheckDigit = aadhaar.dropLast(1) + ((aadhaar.last().digitToInt() + 1) % 10)
        val startsWithOne = verhoeffValid("13456789012")

        listOf(wrongCheckDigit, startsWithOne, "Plot 4, Sector 12").forEach { form(addressLine = it).toDetails(today) }
    }

    @Test
    fun `Verhoeff check digits match the published example`() {
        Verhoeff.checkDigit("236") shouldBe 3
        Verhoeff.isValid("2363") shouldBe true
        Verhoeff.isValid("2364") shouldBe false
    }

    @Test
    fun `patient numbers have eight digits after P, and are read with or without the zeros`() {
        PatientNumber.of(12_345).value shouldBe "P00012345"
        PatientNumber.of(123_456_789).value shouldBe "P123456789"
        listOf("P12345", "p00012345", "P 12345").forEach { PatientNumber.parse(it) shouldBe PatientNumber.of(12_345) }
        listOf("P0", "12345", "PX123", "P").forEach { PatientNumber.parse(it) shouldBe null }
    }

    private fun verhoeffValid(eleven: String): String = eleven + Verhoeff.checkDigit(eleven)
}

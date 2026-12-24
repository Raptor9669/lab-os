package com.labos.identity.internal.domain

import com.labos.testkit.Verifies
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldNotContain
import org.junit.jupiter.api.Test

/** ABHA numbers and addresses (ADR-119), all invented. */
@Verifies("REQ-IDEN-016")
class AbhaTest {
    @Test
    fun `a number is 14 digits, with or without separators, and never prints in full`() {
        listOf("12345678901234", "12-3456-7890-1234", " 12 3456 7890 1234").forEach {
            AbhaNumber.of(it).digits shouldBe "12345678901234"
        }
        AbhaNumber.of("12345678901234").toString() shouldNotContain "1234567890"
        listOf("1234567890123", "123456789012345", "1234567890123a", "१२३४५६७८९०१२३४").forEach {
            shouldThrow<InvalidAbhaNumber> { AbhaNumber.of(it) }
        }
    }

    @Test
    fun `an Aadhaar number is refused as one, in either field`() {
        val stem = "23456789012"
        val aadhaar = stem + Verhoeff.checkDigit(stem)
        shouldThrow<AadhaarNumberNotAllowed> { AbhaNumber.of(aadhaar) }
        shouldThrow<AadhaarNumberNotAllowed> { AbhaAddress.of("$aadhaar@abdm") }
    }

    @Test
    fun `an address is kept in lower case, and blanks are none`() {
        AbhaAddress.of(" Invented.Patient_2@ABDM ").value shouldBe "invented.patient_2@abdm"
        listOf("invented", "@abdm", "_x@abdm", "x@abdm.in", "a b@abdm").forEach {
            shouldThrow<InvalidAbhaAddress> { AbhaAddress.of(it) }
        }
        Abha.of(" ", null) shouldBe Abha()
    }

    @Test
    fun `a search reads them, and a mobile number written with 0091 stays a mobile number`() {
        PatientQuery.of("12-3456-7890-1234") shouldBe PatientQuery.ByAbhaNumber(AbhaNumber.of("12345678901234"))
        PatientQuery.of("Name@abdm") shouldBe PatientQuery.ByAbhaAddress(AbhaAddress.of("name@abdm"))
        PatientQuery.of("00919876543210") shouldBe PatientQuery.ByMobile(MobileNumber.of("9876543210"))
        shouldThrow<InvalidSearchQuery> { PatientQuery.of("name@example.com") }
    }
}

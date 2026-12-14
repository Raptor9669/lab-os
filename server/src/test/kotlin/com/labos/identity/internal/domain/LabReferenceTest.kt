package com.labos.identity.internal.domain

import com.labos.testkit.Verifies
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

@Verifies("REQ-IDEN-009")
class LabReferenceTest {
    @Test
    fun `a lab reference is kept in capitals, without the spaces around it`() {
        LabReference.of("  lab/2027/00451 ").value shouldBe "LAB/2027/00451"
        LabReference.of("ab-12") shouldBe LabReference.of("AB-12")
        LabReference.of("7").value shouldBe "7"
        LabReference.of("op.12_a").value shouldBe "OP.12_A"
    }

    @Test
    fun `a lab reference starts with a letter or a digit, and has at most forty characters of its own set`() {
        listOf("", " ", "-12", "/A", "LAB 12", "LAB#12", "लैब12", "A".repeat(LabReference.MAX_LENGTH + 1)).forEach { entered ->
            shouldThrow<InvalidLabReference> { LabReference.of(entered) }
        }
        LabReference.of("A".repeat(LabReference.MAX_LENGTH)).value.length shouldBe LabReference.MAX_LENGTH
    }

    @Test
    @Verifies("REQ-IDEN-004")
    fun `an Aadhaar number is never a lab reference`() {
        val aadhaar = "23456789012".let { it + Verhoeff.checkDigit(it) }

        shouldThrow<AadhaarNumberNotAllowed> { LabReference.of(aadhaar) }
        shouldThrow<AadhaarNumberNotAllowed> { LabReference.of("UID-$aadhaar") }
    }
}

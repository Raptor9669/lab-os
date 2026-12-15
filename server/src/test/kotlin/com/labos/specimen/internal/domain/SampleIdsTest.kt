package com.labos.specimen.internal.domain

import com.labos.platform.FieldError
import com.labos.testkit.Verifies
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import org.junit.jupiter.api.Test

internal class SampleIdsTest {
    @Test
    @Verifies("REQ-SPEC-001")
    fun `a sample ID is the serial's 9 digits and their Damm check digit`() {
        // The worked example of Damm's algorithm: 572 checks with 4.
        Damm.checkDigit("572") shouldBe '4'
        Damm.checks("5724") shouldBe true
        SampleId.of(1).value shouldBe "0000000013"
        SampleId.of(SampleId.MAX_SERIAL).value shouldBe "9999999990"
    }

    @Test
    @Verifies("REQ-SPEC-004")
    fun `a mistyped digit or two swapped neighbours never check`() {
        val id = SampleId.of(123_456_789).value
        id.indices.forEach { at ->
            ('0'..'9').filter { it != id[at] }.forEach { digit ->
                Damm.checks(id.replaceRange(at, at + 1, digit.toString())) shouldBe false
            }
        }
        (0 until id.length - 1).filter { id[it] != id[it + 1] }.forEach { at ->
            val swapped = id.substring(0, at) + id[at + 1] + id[at] + id.substring(at + 2)
            Damm.checks(swapped) shouldBe false
        }
    }

    @Test
    @Verifies("REQ-SPEC-004")
    fun `typed text is a sample ID only with 10 digits that check`() {
        SampleId.parse(" 0000000013 ", "sampleId").shouldBeInstanceOf<SampleId.Result.Parsed>().id.value shouldBe "0000000013"
        SampleId.parse("0000000012", "sampleId") shouldBe SampleId.Result.Refused(FieldError("sampleId", "CheckDigit"))
        listOf("000000013", "00000000130", "00000000I3", "").forEach {
            SampleId.parse(it, "sampleId") shouldBe SampleId.Result.Refused(FieldError("sampleId", "Format"))
        }
    }
}

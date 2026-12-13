package com.labos.platform.internal.logging

import com.labos.testkit.Verifies
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

@Verifies("REQ-SEC-001")
class PersonalDataMaskTest {
    @Test
    fun `masks mobile numbers, email addresses and 12-digit numbers`() {
        PersonalDataMask.mask("call 9876543210, +91 98765 43210, 919876543210 or +91-9876543210") shouldBe
            "call [phone], [phone], [phone] or [phone]"
        PersonalDataMask.mask("mail asha.verma@example.in now") shouldBe "mail [email] now"
        PersonalDataMask.mask("aadhaar 2345 6789 0123 and 234567890123 and 2345-6789-0123") shouldBe
            "aadhaar [number] and [number] and [number]"
    }

    @Test
    fun `leaves IDs, timestamps and ordinary numbers alone`() {
        val line = "tenant 019b1a00-0000-7000-8000-123456789012 at 1734150000123 took 42 ms, sample 1234567890"

        PersonalDataMask.mask(line) shouldBe line
    }

    @Test
    fun `the JSON masker changes only values that contain personal data`() {
        val masker = PersonalDataValueMasker()

        masker.mask(null, "phone 9876543210") shouldBe "phone [phone]"
        masker.mask(null, "nothing to hide").shouldBeNull()
        masker.mask(null, 9876543210L).shouldBeNull()
    }
}

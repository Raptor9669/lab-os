package com.labos.consent.internal.domain

import com.labos.platform.FieldError
import com.labos.testkit.Verifies
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

@Verifies("REQ-CONS-002")
class NoticeDetailsTest {
    @Test
    fun `each detail is kept on one line, trimmed, with single spaces`() {
        val details = NoticeDetails.of("  Demo   Diagnostics ", "12 Fixture Road,\n Pune", " privacy@demo.example", "+91 20 5550-0100 ")

        details.fiduciaryName shouldBe "Demo Diagnostics"
        details.fiduciaryAddress shouldBe "12 Fixture Road, Pune"
        details.contactEmail shouldBe "privacy@demo.example"
        details.contactPhone shouldBe "+91 20 5550-0100"
    }

    @Test
    fun `blank, overlong or malformed details are refused, naming each field`() {
        val refused = shouldThrow<InvalidNoticeDetails> { NoticeDetails.of("   ", "x".repeat(501), "privacy at demo", "phone") }

        refused.code shouldBe "CONSENT_NOTICE_DETAILS_INVALID"
        refused.fieldErrors shouldContainExactlyInAnyOrder
            listOf(
                FieldError("fiduciaryName", "NotBlank"),
                FieldError("fiduciaryAddress", "Size"),
                FieldError("contactEmail", "Pattern"),
                FieldError("contactPhone", "Pattern"),
            )
    }
}

package com.labos.platform

import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldStartWith
import org.junit.jupiter.api.Test

internal class QrCodesTest {
    private val link = "https://patient.example.invalid/c/" + "A".repeat(PatientLinkToken.LENGTH)

    @Test
    fun `a QR code is a square SVG with its quiet zone, and the same text always draws the same code`() {
        val svg = QrCodes.svg(link)
        val size = checkNotNull(Regex("""viewBox="0 0 (\d+) (\d+)"""").find(svg)).groupValues

        svg shouldStartWith "<svg xmlns=\"http://www.w3.org/2000/svg\""
        size[1] shouldBe size[2]
        // A QR code is 17 + 4 × version modules wide, with four light modules on each side.
        ((size[1].toInt() - 8 - 17) % 4) shouldBe 0
        svg shouldContain "M4,4h1v1h-1z"
        QrCodes.svg(link) shouldBe svg
    }
}

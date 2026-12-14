package com.labos.test.golden

import com.labos.testkit.Verifies
import io.kotest.matchers.collections.shouldContainAll
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldStartWith
import org.apache.pdfbox.Loader
import org.junit.jupiter.api.Test

/**
 * The Hindi golden test (implementation guide §18, Phase 0.5): a report with a patient summary in
 * Hindi, rendered through our Gotenberg image, against the baseline a person approved.
 */
@Verifies("REQ-REPT-001")
class ReportRenderingGoldenTest {
    @Test
    fun `a two-page report with a Hindi summary renders as approved`() {
        GoldenPdf.assertMatchesBaseline("hindi-summary", hindiSummary)
    }

    @Test
    fun `a report that renders differently, with the same text, fails`() {
        // Another Devanagari font for one word: what a font change in the image would do.
        val fixture = ReportFixture.load("hindi-summary")
        val oneWordChanged =
            String(fixture.index).replace("स्वास्थ्य", "<span style=\"font-family: 'Noto Serif Devanagari'\">स्वास्थ्य</span>")

        val differences = GoldenPdf.differencesFrom("hindi-summary", Gotenberg.render(fixture.copy(index = oneWordChanged.toByteArray())))

        differences.single() shouldStartWith "page 2: "
    }

    @Test
    fun `Hindi is set in Noto Sans Devanagari and English in Noto Sans, with no fallback font`() {
        val fonts =
            Loader.loadPDF(hindiSummary).use { document ->
                document.pages.flatMap { page ->
                    page.resources.fontNames.map { page.resources.getFont(it).name.substringAfter('+') }
                }.toSet()
            }

        fonts shouldBe setOf("NotoSans-Regular", "NotoSans-Bold", "NotoSansDevanagari-Regular", "NotoSansDevanagari-Bold")
    }

    @Test
    fun `every page has the running header and its page number out of the total`() {
        val pages = RenderedPdf.of(hindiSummary).pageTexts

        pages shouldHaveSize 2
        pages.forEachIndexed { index, text ->
            text shouldContain "Demo Diagnostics"
            text shouldContain "Page ${index + 1} of 2"
        }
        pages.last().lines() shouldContainAll listOf("End of report")
    }

    private companion object {
        val hindiSummary: ByteArray by lazy { Gotenberg.render(ReportFixture.load("hindi-summary")) }
    }
}

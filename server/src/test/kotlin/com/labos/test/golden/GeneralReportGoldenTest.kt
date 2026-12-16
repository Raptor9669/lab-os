package com.labos.test.golden

import com.labos.reporting.internal.domain.ReportModel
import com.labos.reporting.internal.domain.ReportTemplate
import com.labos.reporting.internal.render.GotenbergClient
import com.labos.reporting.internal.render.RendererEndpoint
import com.labos.reporting.internal.render.RendererProperties
import com.labos.reporting.internal.render.ReportRenderer
import com.labos.reporting.internal.render.ReportTemplates
import com.labos.testkit.Verifies
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.apache.pdfbox.Loader
import org.junit.jupiter.api.Test
import java.net.URI

/**
 * The general template (ADR-046), rendered by the server's own renderer through our Gotenberg
 * image, against the baseline a person approved (ADR-029). The model is a fixture: invented people,
 * values and placeholder intervals, not a medical report.
 */
@Verifies("REQ-REPT-001", "REQ-REPT-005")
class GeneralReportGoldenTest {
    @Test
    fun `a preview of a report with two tests renders as approved`() {
        GoldenPdf.assertMatchesBaseline("general-preview", preview)
    }

    @Test
    fun `it is set in Noto Sans only, with the running header and page numbers on every page`() {
        val fonts =
            Loader.loadPDF(preview).use { document ->
                document.pages.flatMap { page ->
                    page.resources.fontNames.map { page.resources.getFont(it).name.substringAfter('+') }
                }.toSet()
            }
        fonts shouldBe setOf("NotoSans-Regular", "NotoSans-Bold")

        val pages = RenderedPdf.of(preview).pageTexts
        pages shouldHaveSize 1
        pages.single().let {
            it shouldContain "Fixture Diagnostics"
            it shouldContain "CE Registration No. FIX/0001"
            it shouldContain "Page 1 of 1"
            it shouldContain "Preview: not a signed report"
        }
    }

    private companion object {
        val renderer =
            ReportRenderer(
                ReportTemplates(),
                GotenbergClient(RendererEndpoint { Gotenberg.url }, RendererProperties(URI.create("http://unused"))),
            )

        val model =
            ReportModel(
                template = ReportTemplate.GENERAL,
                lab =
                    ReportModel.Lab(
                        name = "Fixture Diagnostics",
                        legalName = "Fixture Diagnostics Private Limited",
                        site = "Sector 14",
                        address = listOf("12 Fixture Road, Sector 14", "Gurugram 122001"),
                        registration = "CE Registration No. FIX/0001",
                    ),
                patient = ReportModel.Patient("Fixture Patient", "P-000001", "33 years", "Female", "MAIN-2612-0001"),
                tests =
                    listOf(
                        ReportModel.Test(
                            name = "Complete blood count",
                            method = "Fixture method",
                            sample = "EDTA",
                            sampleId = "2612160001",
                            collectedAt = "16-12-2026 09:12",
                            receivedAt = "16-12-2026 09:42",
                            lines =
                                listOf(
                                    ReportModel.Line("Haemoglobin", "9.8", "g/dL", "12.0–15.5", "L"),
                                    ReportModel.Line("Total leucocyte count", "7.50", "10³/µL", "4.0–11.0", ""),
                                    ReportModel.Line("Platelet count", "468", "10³/µL", "150–410", "H"),
                                ),
                        ),
                        ReportModel.Test(
                            name = "ABO blood group",
                            method = null,
                            sample = "EDTA",
                            sampleId = "2612160001",
                            collectedAt = "16-12-2026 09:12",
                            receivedAt = "16-12-2026 09:42",
                            lines = listOf(ReportModel.Line("Blood group", "B", "", "", "")),
                        ),
                    ),
                pending = listOf("Erythrocyte sedimentation rate"),
                preview = true,
            )

        val preview: ByteArray by lazy { renderer.pdf(model) }
    }
}

package com.labos.test.golden

import com.labos.platform.FileKind
import com.labos.platform.FileStore
import com.labos.platform.QrCodes
import com.labos.platform.StoredFile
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
import io.kotest.matchers.string.shouldNotContain
import org.apache.pdfbox.Loader
import org.junit.jupiter.api.Test
import java.net.URI
import java.time.Instant

/**
 * The general template (ADR-046), rendered by the server's own renderer through our Gotenberg
 * image, against the baseline a person approved (ADR-029). The model is a fixture: invented people,
 * values and placeholder intervals, not a medical report.
 */
@Verifies("REQ-REPT-001", "REQ-REPT-005", "REQ-REPT-037")
class GeneralReportGoldenTest {
    @Test
    fun `a preview of a report with two tests renders as approved`() {
        GoldenPdf.assertMatchesBaseline("general-preview", preview)
    }

    @Test
    @Verifies("REQ-REPT-008")
    fun `a version being signed carries its signatory, the time authorised and the verification QR code, as approved`() {
        GoldenPdf.assertMatchesBaseline("general-signed", signed)
        RenderedPdf.of(signed).pageTexts.single().let {
            it shouldContain "Authorised by\nDr Fixture Signatory\nMD (Pathology)"
            it shouldContain "To verify this report, scan the code or open $VERIFICATION_URL"
            it shouldNotContain "Preview"
        }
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

    /** These reports have no logo, so nothing is read. */
    private object NoFiles : FileStore {
        override fun store(
            kind: FileKind,
            name: String,
            content: ByteArray,
            retainUntil: Instant,
        ): StoredFile = error("The golden reports store nothing")

        override fun read(file: StoredFile): ByteArray = error("The golden reports have no logo")

        override fun delete(file: StoredFile) = error("The golden reports delete nothing")
    }

    private companion object {
        val renderer =
            ReportRenderer(
                ReportTemplates(),
                GotenbergClient(RendererEndpoint { Gotenberg.url }, RendererProperties(URI.create("http://unused"))),
                NoFiles,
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
                            sample = "Blood specimen (EDTA)",
                            sampleId = "2612160001",
                            collectedAt = "16-12-2026 09:12",
                            receivedAt = "16-12-2026 09:42",
                            lines =
                                listOf(
                                    ReportModel.Line("Haemoglobin", "9.8", "g/dL", "12.0–15.5", "L"),
                                    ReportModel.Line("Total leucocyte count", "7.50", "10³/µL", "4.0–11.0", ""),
                                    ReportModel.Line("Platelet count", "468", "10³/µL", "150–410", "H"),
                                ),
                            comment = "Placeholder comment on the test, as the lab's pathologist approved it.\nIt keeps its line breaks.",
                        ),
                        ReportModel.Test(
                            name = "ABO blood group",
                            method = null,
                            sample = "Blood specimen (EDTA)",
                            sampleId = "2612160001",
                            collectedAt = "16-12-2026 09:12",
                            receivedAt = "16-12-2026 09:42",
                            lines = listOf(ReportModel.Line("Blood group", "B", "", "", "")),
                        ),
                    ),
                pending = listOf("Erythrocyte sedimentation rate"),
                preview = true,
                flagKey = listOf("L below the reference interval", "H above the reference interval"),
            )

        val preview: ByteArray by lazy { renderer.pdf(model) }

        /** A made-up lab's reference, fixed so the QR code is the same each time. */
        const val VERIFICATION_URL = "https://verify.example.in/r/AZQ5BFGwcHWmzv9LxNZr3QGUOQRRsHB1ps7_S8TWa90"

        val signed: ByteArray by lazy {
            renderer.pdf(
                model.copy(
                    pending = emptyList(),
                    preview = false,
                    signature =
                        ReportModel.Signature(
                            signatory = "Dr Fixture Signatory",
                            qualifications = "MD (Pathology)",
                            registration = "Fixture Medical Council, Reg. No. FMC/0001",
                            authorisedAt = "16-12-2026 14:05",
                            verificationUrl = VERIFICATION_URL,
                            qrCode = QrCodes.svgDataUri(VERIFICATION_URL),
                        ),
                ),
            )
        }
    }
}

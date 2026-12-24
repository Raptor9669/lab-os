package com.labos.reporting.internal.web

import com.jayway.jsonpath.JsonPath
import com.labos.platform.StandardRole
import com.labos.test.IntegrationTest
import com.labos.test.TestLabs
import com.labos.test.TestReports
import com.labos.test.csrfToken
import com.labos.test.golden.RenderedPdf
import com.labos.testkit.Verifies
import io.kotest.matchers.collections.shouldContainAll
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import org.apache.pdfbox.Loader
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.HttpMethod
import org.springframework.http.MediaType
import org.springframework.mock.web.MockMultipartFile
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.delete
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.multipart
import org.springframework.test.web.servlet.put
import org.springframework.test.web.servlet.request.RequestPostProcessor
import java.awt.Color
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.util.UUID
import javax.imageio.ImageIO

/**
 * How the lab's reports look (REQ-REPT-044, ADR-155): its logo, typeface, sides and footer, and the sample that
 * shows them. Invented patients and values, placeholder ranges: not a medical report.
 */
@IntegrationTest
internal class ReportAppearanceTest
    @Autowired
    constructor(
        private val mvc: MockMvc,
        private val reports: TestReports,
        private val labs: TestLabs,
    ) {
        @Test
        @Verifies("REQ-REPT-044")
        fun `a report prints the lab's logo, typeface and footer, and a signed version keeps those of its day`() {
            val lab = reports.lab()
            val admin = labs.staff(lab.tenant, StandardRole.LAB_ADMIN)
            val signatory = labs.staff(lab.tenant, StandardRole.SIGNATORY)
            val report = reports.ready(lab, labs.patient(labs.staff(lab.tenant, StandardRole.FRONT_DESK)))
            val plain = preview(signatory, report.id)

            upload(admin, version = 0, png(Color.RED)).andExpect {
                status { isOk() }
                jsonPath("$.logo") { value(true) }
                jsonPath("$.version") { value(1) }
            }
            change(
                admin,
                version = 1,
                """{"typeface":"serif","signatureSide":"right","symbolSide":"left","footer":" $FOOTER "}""",
            ).andExpect {
                status { isOk() }
                jsonPath("$.logo") { value(true) }
                jsonPath("$.appearance.typeface") { value("serif") }
                jsonPath("$.appearance.signatureSide") { value("right") }
                jsonPath("$.appearance.symbolSide") { value("left") }
                jsonPath("$.appearance.footer") { value(FOOTER) }
            }

            val designed = preview(signatory, report.id)
            RenderedPdf.of(plain).text shouldNotContain FOOTER
            RenderedPdf.of(designed).text shouldContain FOOTER
            reds(plain) shouldBe 0
            (reds(designed) > LOGO_PIXELS) shouldBe true
            fonts(plain) shouldBe setOf("NotoSans-Regular", "NotoSans-Bold")
            fonts(designed) shouldBe setOf("NotoSerif-Regular", "NotoSerif-Bold")

            val version = reports.sign(lab, report.id)
            val signed = versionPdf(signatory, report.id, version)
            removeLogo(admin, version = 2).andExpect {
                status { isOk() }
                jsonPath("$.logo") { value(false) }
                jsonPath("$.appearance.footer") { value(FOOTER) }
            }
            versionPdf(signatory, report.id, version) shouldBe signed
            (reds(signed) > LOGO_PIXELS) shouldBe true
            labs.audited(lab.tenant, "reporting") shouldContainAll
                listOf(
                    "reporting.report-settings.logo-uploaded",
                    "reporting.report-settings.changed",
                    "reporting.report-settings.logo-removed",
                )
        }

        @Test
        @Verifies("REQ-REPT-044")
        fun `the sample shows the lab's own details and settings, and says it is one`() {
            val lab = reports.lab()
            val admin = labs.staff(lab.tenant, StandardRole.LAB_ADMIN)
            change(admin, version = 0, """{"footer":"$FOOTER"}""").andExpect { status { isOk() } }

            val sample =
                mvc.get("$SETTINGS/sample") { with(admin) }.andExpect {
                    status { isOk() }
                    content { contentType(MediaType.APPLICATION_PDF) }
                    header { string("Cache-Control", "no-store, private") }
                }
            RenderedPdf.of(sample.andReturn().response.contentAsByteArray).text.let {
                it shouldContain "SAMPLE"
                it shouldContain "DO NOT USE"
                it shouldContain "Sample patient"
                it shouldContain "Test Lab"
                it shouldContain FOOTER
            }
            mvc.get("$SETTINGS/sample") { with(labs.staff(lab.tenant, StandardRole.SIGNATORY)) }.andExpect { status { isForbidden() } }
        }

        @Test
        @Verifies("REQ-REPT-044")
        fun `a logo that isn't a small PNG, a footer of two lines and a change over another's are refused`() {
            val lab = reports.lab()
            val admin = labs.staff(lab.tenant, StandardRole.LAB_ADMIN)

            listOf(ByteArray(0) to "Empty", "GIF89a, not a PNG at all".toByteArray() to "Type", png(Color.RED, side = 2001) to "Size")
                .forEach { (content, error) ->
                    upload(admin, version = 0, content).andExpect {
                        status { isBadRequest() }
                        jsonPath("$.code") { value("REPORTING_REPORT_SETTINGS_INVALID") }
                        jsonPath("$.errors[0].field") { value("logo") }
                        jsonPath("$.errors[0].code") { value(error) }
                    }
                }
            change(admin, version = 0, """{"footer":"One line\nand another"}""").andExpect {
                status { isBadRequest() }
                jsonPath("$.errors[0].field") { value("appearance.footer") }
            }
            upload(admin, version = 0, png(Color.RED)).andExpect { status { isOk() } }
            upload(admin, version = 0, png(Color.BLUE)).andExpect { status { isPreconditionFailed() } }
            removeLogo(admin, version = 0).andExpect { status { isPreconditionFailed() } }
            val signatory = labs.staff(lab.tenant, StandardRole.SIGNATORY)
            upload(signatory, version = 1, png(Color.BLUE)).andExpect { status { isForbidden() } }
            removeLogo(signatory, version = 1).andExpect { status { isForbidden() } }
        }

        private fun change(
            admin: RequestPostProcessor,
            version: Int,
            appearance: String,
        ): ResultActionsDsl =
            mvc.put(SETTINGS) {
                with(admin)
                with(csrfToken())
                header("If-Match", "\"$version\"")
                contentType = MediaType.APPLICATION_JSON
                content = """{"earlierResults":0,"appearance":$appearance}"""
            }

        private fun upload(
            staff: RequestPostProcessor,
            version: Int,
            content: ByteArray,
        ): ResultActionsDsl =
            mvc.multipart(HttpMethod.PUT, "$SETTINGS/logo") {
                file(MockMultipartFile("file", "logo.png", "image/png", content))
                with(staff)
                with(csrfToken())
                header("If-Match", "\"$version\"")
            }

        private fun removeLogo(
            staff: RequestPostProcessor,
            version: Int,
        ): ResultActionsDsl =
            mvc.delete("$SETTINGS/logo") {
                with(staff)
                with(csrfToken())
                header("If-Match", "\"$version\"")
            }

        private fun preview(
            staff: RequestPostProcessor,
            report: UUID,
        ): ByteArray = pdf(staff, "$REPORTS/$report/preview")

        private fun versionPdf(
            staff: RequestPostProcessor,
            report: UUID,
            version: UUID,
        ): ByteArray = pdf(staff, "$REPORTS/$report/versions/$version/pdf")

        private fun pdf(
            staff: RequestPostProcessor,
            path: String,
        ): ByteArray =
            mvc
                .get(path) { with(staff) }
                .andExpect { status { isOk() } }
                .andReturn()
                .response.contentAsByteArray

        /** How many pixels of the first page are the test logo's red. */
        private fun reds(pdf: ByteArray): Int {
            val page = RenderedPdf.of(pdf).pageImages.first()
            return (0 until page.height).sumOf { y -> (0 until page.width).count { x -> page.getRGB(x, y) == Color.RED.rgb } }
        }

        private fun fonts(pdf: ByteArray): Set<String> =
            Loader.loadPDF(pdf).use { document ->
                document.pages
                    .flatMap { page -> page.resources.fontNames.map { page.resources.getFont(it).name.substringAfter('+') } }
                    .toSet()
            }

        /** An invented square of [color], [side] pixels a side, standing in for a logo. */
        private fun png(
            color: Color,
            side: Int = 120,
        ): ByteArray {
            val image = BufferedImage(side, side, BufferedImage.TYPE_INT_RGB)
            image.createGraphics().apply {
                this.color = color
                fillRect(0, 0, side, side)
                dispose()
            }
            return ByteArrayOutputStream().also { ImageIO.write(image, "png", it) }.toByteArray()
        }

        private companion object {
            const val SETTINGS = "/api/v1/reporting/report-settings"
            const val REPORTS = "/api/v1/reporting/reports"
            const val FOOTER = "Fixture helpline 1800-000-0000, fixture.example.in"

            /** Fewer than a printed 18 mm square has at the test's resolution. */
            const val LOGO_PIXELS = 1000
        }
    }

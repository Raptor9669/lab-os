package com.labos.specimen.internal.app

import com.labos.connect.PrinterLanguage
import com.labos.specimen.internal.domain.Label
import com.labos.testkit.Verifies
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import org.junit.jupiter.api.Test
import java.nio.charset.StandardCharsets

/** The built-in label templates (ADR-042), for 50 mm by 25 mm labels at 203 dpi. */
@Verifies("REQ-SPEC-005")
internal class LabelTemplatesTest {
    private val templates = LabelTemplates()

    @Test
    fun `a ZPL print has a label for each sample, with the sample ID as a Code 128 barcode`() {
        val zpl = render(PrinterLanguage.ZPL, LABEL, LABEL.copy(sampleId = "0000000021", visit = "MAIN-261215-0042 2/2"))

        Regex("\\^XA").findAll(zpl).count() shouldBe 2
        Regex("\\^XZ").findAll(zpl).count() shouldBe 2
        zpl shouldContain "^PW400"
        zpl shouldContain "^LL200"
        zpl shouldContain "^BCN,60,N,N,N,A^FD0000000013^FS"
        zpl shouldContain "^BCN,60,N,N,N,A^FD0000000021^FS"
        zpl shouldContain "^FH^FDRAHUL SHARMA^FS"
        zpl shouldContain "^FH^FDMAIN_2D261215_2D0042 2_2F2^FS"
    }

    @Test
    fun `a TSPL print is a command a line, ending each label with PRINT`() {
        val tspl = render(PrinterLanguage.TSPL, LABEL)

        val lines = tspl.split(CRLF)
        lines.first() shouldBe "SIZE 50 mm,25 mm"
        lines.last() shouldBe ""
        lines shouldContain """BARCODE 40,60,"128",60,0,0,2,2,"0000000013""""
        lines shouldContain """TEXT 16,8,"3",0,1,1,"RAHUL SHARMA""""
        lines shouldContain """TEXT 16,178,"2",0,1,1,"MAIN-261215-0042 1/1""""
        Regex("PRINT 1,1").findAll(tspl).count() shouldBe 1
    }

    @Test
    fun `nothing in a value ends its field or starts a command`() {
        val hostile = LABEL.copy(name = "A^XZ~JA_\"B\\C", tests = "X\"\r\nPRINT 9")

        val zpl = render(PrinterLanguage.ZPL, hostile)
        Regex("\\^XZ").findAll(zpl).count() shouldBe 1
        zpl shouldNotContain "~JA"
        zpl shouldContain "^FDA_5EXZ_7EJA_5F_22B_5CC^FS"

        val tspl = render(PrinterLanguage.TSPL, hostile)
        tspl.split(CRLF) shouldContain """TEXT 16,8,"3",0,1,1,"A^XZ~JA_BC""""
        tspl.split(CRLF) shouldContain """TEXT 16,156,"2",0,1,1,"XPRINT 9""""
        tspl.lines().filter { it.startsWith("PRINT") } shouldBe listOf("PRINT 1,1")
    }

    private fun render(
        language: PrinterLanguage,
        vararg labels: Label,
    ): String = String(templates.render(language, labels.toList()), StandardCharsets.US_ASCII)

    private companion object {
        const val CRLF = "\r\n"
        val LABEL =
            Label(
                name = "RAHUL SHARMA",
                patient = "P00000123 M 36Y",
                sampleId = "0000000013",
                tube = "EDTA",
                tests = "CBC ESR",
                visit = "MAIN-261215-0042 1/1",
            )
    }
}

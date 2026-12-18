package com.labos.reporting.internal.domain

import com.labos.catalog.TestId
import com.labos.catalog.TestVersionId
import com.labos.orders.OrderItemId
import com.labos.quality.ReportAccreditation
import com.labos.reporting.internal.render.ReportTemplates
import com.labos.testkit.Verifies
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import org.junit.jupiter.api.Test
import tools.jackson.databind.json.JsonMapper
import java.nio.charset.StandardCharsets
import java.util.UUID

/**
 * What a report claims of its site's NABL accreditation (REQ-REPT-025, ADR-084): invented tests,
 * values and an invented certificate, with a few bytes standing in for the symbol.
 */
@Verifies("REQ-REPT-025")
class ReportAccreditationTest {
    private val base = ReportContentFixture.content()
    private val cbc = base.tests.single()
    private val abo =
        cbc.copy(
            item = cbc.item.copy(id = OrderItemId(UUID.randomUUID()), line = 2, testVersionId = TestVersionId(UUID.randomUUID())),
            version = cbc.version.copy(testId = TestId(UUID.randomUUID()), name = "ABO blood group"),
        )
    private val sentOut =
        abo.copy(
            item = abo.item.copy(id = OrderItemId(UUID.randomUUID()), line = 3, sentOutTo = "Fixture Reference Lab, Pune"),
            version = abo.version.copy(testId = TestId(UUID.randomUUID()), name = "Vitamin D"),
        )

    @Test
    fun `a report with a test in scope prints the symbol and certificate, and marks every other test`() {
        val model = model(listOf(cbc, abo), scope = setOf(cbc.version.testId))

        model.accreditation?.certificate shouldBe "MC-0001"
        model.accreditation?.symbol shouldBe "data:image/png;base64,${java.util.Base64.getEncoder().encodeToString(SYMBOL)}"
        model.tests.map { it.name to it.outsideScope } shouldContainExactly
            listOf("Complete blood count" to false, "ABO blood group" to true)

        val html = html(model)
        html.index shouldContain "ABO blood group *"
        html.index shouldContain "* Not in the scope of the lab's NABL accreditation."
        html.index shouldNotContain "Complete blood count *"
        html.header shouldContain "Certificate No. MC-0001"
        html.header shouldContain "alt=\"NABL symbol\""
    }

    @Test
    fun `a test sent out is outside the lab's scope whatever the list says`() {
        val model = model(listOf(cbc, sentOut), scope = setOf(cbc.version.testId, sentOut.version.testId))

        model.tests.map { it.outsideScope } shouldContainExactly listOf(false, true)
    }

    @Test
    fun `a report with no test in scope claims nothing and marks nothing, and hashes as one without an accreditation`() {
        val claimed = model(listOf(sentOut, abo), scope = setOf(sentOut.version.testId))
        val none = ReportModel.of(base.copy(tests = listOf(sentOut, abo)), preview = false)

        claimed.accreditation.shouldBeNull()
        claimed.tests.map { it.outsideScope } shouldContainExactly listOf(false, false)
        val mapper = JsonMapper.builder().findAndAddModules().build()
        mapper.writeValueAsString(claimed) shouldBe mapper.writeValueAsString(none)
        html(claimed).header shouldNotContain "Certificate No."
    }

    @Test
    fun `a letterhead copy prints the symbol in the page, as the stationery has the header`() {
        val model = model(listOf(cbc), scope = setOf(cbc.version.testId)).copy(letterhead = true)

        val html = html(model)
        html.index shouldContain "Certificate No. MC-0001"
        html.header shouldNotContain "Certificate No."
    }

    private fun model(
        tests: List<ReportTest>,
        scope: Set<TestId>,
    ): ReportModel {
        val visit = base.visit.copy(items = tests.map { it.item })
        val content = base.copy(visit = visit, tests = tests, accreditation = ReportAccreditation("MC-0001", SYMBOL, scope))
        return ReportModel.of(content, preview = false)
    }

    private fun html(model: ReportModel): Html {
        val rendered = ReportTemplates().render(model)
        return Html(String(rendered.index, StandardCharsets.UTF_8), String(rendered.header, StandardCharsets.UTF_8))
    }

    private class Html(
        val index: String,
        val header: String,
    )

    private companion object {
        /** Not a real PNG: the model and templates only carry the bytes. */
        val SYMBOL = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 1, 2, 3)
    }
}

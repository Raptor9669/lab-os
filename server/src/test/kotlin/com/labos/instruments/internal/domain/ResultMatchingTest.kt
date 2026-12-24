package com.labos.instruments.internal.domain

import com.labos.astm.ResultLine
import com.labos.catalog.TestId
import com.labos.catalog.TestVersionId
import com.labos.instruments.AnalyzerId
import com.labos.orders.OrderItemId
import com.labos.platform.DeviceId
import com.labos.platform.SiteId
import com.labos.specimen.SpecimenId
import com.labos.testkit.Verifies
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.time.Duration
import java.time.Instant
import java.util.UUID

/** How each result of an analyzer's message is matched with what the lab ordered (ADR-043). */
internal class ResultMatchingTest {
    private val cbc = TestId(UUID.randomUUID())
    private val glucose = TestId(UUID.randomUUID())
    private val ordered = AcceptedTest(OrderItemId(UUID.randomUUID()), TestVersionId(UUID.randomUUID()), cbc, listOf("WBC", "HGB"))
    private val sample =
        AcceptedSample(
            SpecimenId(UUID.randomUUID()),
            "2612150001",
            SiteId(UUID.randomUUID()),
            Instant.parse("2026-12-15T04:00:00Z"),
            listOf(ordered),
        )
    private val wbc = MappedCode(UUID.randomUUID(), "WBC", cbc, "WBC")
    private val plt = MappedCode(UUID.randomUUID(), "PLT", cbc, "PLT")
    private val glu = MappedCode(UUID.randomUUID(), "GLU", glucose, "GLU")
    private val mappings = listOf(wbc, plt, glu).groupBy { it.code }

    @Test
    @Verifies("REQ-INST-006", "REQ-INST-008", "REQ-INST-009")
    fun `a result is received only through an approved mapping, for an ordered test, from a live analyzer`() {
        val received = ResultMatching.match(line("WBC"), live = true, mappings, sample)
        received shouldBe Match(ResultOutcome.RECEIVED, wbc.mappingId, sample.specimenId, ordered, "WBC")
        ResultMatching.match(line("WBC"), live = false, mappings, sample).outcome shouldBe ResultOutcome.HELD
        ResultMatching.match(line("HGB"), live = true, mappings, sample) shouldBe
            Match(ResultOutcome.UNMAPPED, specimenId = sample.specimenId)
        ResultMatching.match(line("PLT"), live = true, mappings, sample).outcome shouldBe ResultOutcome.NOT_ORDERED
        ResultMatching.match(line("GLU"), live = true, mappings, sample).outcome shouldBe ResultOutcome.NOT_ORDERED
    }

    @Test
    @Verifies("REQ-INST-008")
    fun `a result for an unknown sample waits in the unmatched queue, and a QC result is kept as one`() {
        ResultMatching.match(line("WBC", sampleId = "2612159999"), live = true, mappings, sample = null).outcome shouldBe
            ResultOutcome.UNMATCHED
        ResultMatching.match(line("WBC", sampleId = ""), live = true, mappings, sample = null).outcome shouldBe ResultOutcome.UNMATCHED
        ResultMatching.match(line("WBC", qc = true), live = true, mappings, sample).outcome shouldBe ResultOutcome.QUALITY_CONTROL
        ResultMatching.match(line("WBC", qc = true), live = true, mappings, sample = null).outcome shouldBe ResultOutcome.QUALITY_CONTROL
    }

    @Test
    @Verifies("REQ-INST-007")
    fun `a sample's order-cache codes are the mapped codes of its tests' parameters`() {
        sample.codes(listOf(glu, wbc, plt)) shouldContainExactly listOf("WBC")
        sample.codes(listOf(MappedCode(UUID.randomUUID(), "WBC2", cbc, "WBC"), wbc)) shouldContainExactly listOf("WBC2", "WBC")
        sample.copy(tests = emptyList()).codes(listOf(wbc)) shouldBe emptyList()
    }

    @Test
    @Verifies("REQ-INST-019")
    fun `a code for several tests is a result of the one its sample was taken for, and of neither when it has both`() {
        val afterMeal = MappedCode(UUID.randomUUID(), "GLU", TestId(UUID.randomUUID()), "GLUPP")
        val shared = listOf(glu, afterMeal).groupBy { it.code }

        fun test(
            id: TestId,
            parameter: String,
            dropped: Boolean = false,
        ) = AcceptedTest(OrderItemId(UUID.randomUUID()), TestVersionId(UUID.randomUUID()), id, listOf(parameter), dropped)
        val fasting = test(glucose, "GLU")
        val meal = test(afterMeal.testId, "GLUPP")
        ResultMatching.match(line("GLU"), live = true, shared, sample.copy(tests = listOf(meal))) shouldBe
            Match(ResultOutcome.RECEIVED, afterMeal.mappingId, sample.specimenId, meal, "GLUPP")
        ResultMatching.match(line("GLU"), live = true, shared, sample.copy(tests = listOf(fasting, meal))) shouldBe
            Match(ResultOutcome.AMBIGUOUS, specimenId = sample.specimenId)
        ResultMatching.match(line("GLU"), live = true, shared, sample).outcome shouldBe ResultOutcome.NOT_ORDERED
        val cancelled = test(glucose, "GLU", dropped = true)
        ResultMatching.match(line("GLU"), live = true, shared, sample.copy(tests = listOf(cancelled, meal))).test shouldBe meal
    }

    @Test
    @Verifies("REQ-INST-020")
    fun `no analyzer is asked for a test that was dropped, though a value it sends all the same is matched`() {
        val dropped = sample.copy(tests = listOf(ordered.copy(dropped = true)))
        dropped.codes(listOf(wbc)) shouldBe emptyList()
        ResultMatching.match(line("WBC"), live = true, mappings, dropped).outcome shouldBe ResultOutcome.RECEIVED
    }

    @Test
    @Verifies("REQ-INST-009")
    fun `an analyzer is live from its approval, and a new dialect sends it back to validation`() {
        val approvedAt = Instant.parse("2026-12-15T05:00:00Z")
        val settings =
            AnalyzerSettings(
                "Haematology 1",
                "Make",
                "Model",
                DeviceId(UUID.randomUUID()),
                Link.Network(listens = false, "192.168.1.60", PORT),
                "lis02-a2",
            )
        val live = Analyzer(AnalyzerId(UUID.randomUUID()), sample.siteId, settings, AnalyzerStatus.LIVE, approvedAt, version = 3)

        live.liveAt(approvedAt) shouldBe true
        live.liveAt(approvedAt - Duration.ofSeconds(1)) shouldBe false
        live.copy(status = AnalyzerStatus.VALIDATING, liveSince = null).liveAt(approvedAt) shouldBe false
        val moved = settings.copy(link = Link.Network(listens = false, "192.168.1.61", PORT))
        live.change(moved, sample.siteId).status shouldBe AnalyzerStatus.LIVE
        val redialected = live.change(settings.copy(dialect = "another"), sample.siteId)
        redialected.status shouldBe AnalyzerStatus.VALIDATING
        redialected.liveSince shouldBe null
    }

    private fun line(
        test: String,
        sampleId: String = sample.sampleId,
        qc: Boolean = false,
    ): ResultLine = ResultLine(1, sampleId, test, "7.50", "10*3/uL", "4.0-11.0", "N", "F", "20261215093000", "", qc)

    private companion object {
        const val PORT = 5000
    }
}

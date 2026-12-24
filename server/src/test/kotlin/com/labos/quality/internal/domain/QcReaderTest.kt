package com.labos.quality.internal.domain

import com.labos.catalog.TestId
import com.labos.instruments.AnalyzerCode
import com.labos.instruments.AnalyzerId
import com.labos.instruments.MeasuredParameter
import com.labos.platform.UserId
import com.labos.testkit.Verifies
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** How a control value an analyzer sent is read: by what the lab set up, and nothing else. Invented lots and numbers. */
@Verifies("REQ-QUAL-013", "REQ-QUAL-014")
internal class QcReaderTest {
    private val analyzer = AnalyzerId(UUID.randomUUID())
    private val cbc = TestId(UUID.randomUUID())
    private val at = Instant.parse("2026-12-22T03:00:00Z")
    private val low = material(1)
    private val high = material(2)
    private val setup =
        QcSetup(
            controls = mapOf("QC-L1" to low, "QC-L2" to high, "OLD" to low.copy(expiresOn = LocalDate.parse("2026-12-21"))),
            codes = mapOf("HGB" to listOf(code(TestId(UUID.randomUUID()), "HB"), code(cbc, "HB")), "WBC" to listOf(code(cbc, "TLC"))),
            targets = listOf(target(low), target(high)),
        )

    @Test
    fun `a value is read with its material, target and number`() {
        val read = QcReader.read(reading(" QC-L1 ", "HGB", " 10.10 "), setup) as ReadResult.Value
        read.material shouldBe low
        read.target.materialId shouldBe low.id
        read.value shouldBe BigDecimal("10.10")
        (QcReader.read(reading("QC-L1", "HGB", "10.1", units = ""), setup) is ReadResult.Value) shouldBe true
    }

    @Test
    @Verifies("REQ-INST-018", "REQ-INST-019")
    fun `a code of several tests is read for the one with a target, in any approved spelling of its unit`() {
        val read = QcReader.read(reading("QC-L1", "HGB", "10.1", units = "gm/dl"), setup) as ReadResult.Value
        read.testId shouldBe cbc
        read.value shouldBe BigDecimal("10.1")
    }

    @Test
    fun `a value that can't be recorded waits for the first thing it needs`() {
        waits(reading("QC-L9", "HGB", "10.1")) shouldBe WaitingFor.CONTROL
        waits(reading("QC-L1", "PLT", "10.1")) shouldBe WaitingFor.MAPPING
        waits(reading("OLD", "HGB", "10.1")) shouldBe WaitingFor.MATERIAL
        waits(reading("QC-L1", "WBC", "7.5")) shouldBe WaitingFor.TARGET
        listOf("----", "> 25", "1e3", "", "1.1234567").forEach { waits(reading("QC-L1", "HGB", it)) shouldBe WaitingFor.NUMBER }
        waits(reading("QC-L1", "HGB", "101", units = "g/L")) shouldBe WaitingFor.UNIT
    }

    @Test
    fun `a message's levels are one run, and a control it has twice is a second run`() {
        val values =
            listOf(reading("QC-L1", "HGB", "10.1"), reading("QC-L2", "HGB", "15.0"), reading("QC-L1", "HGB", "10.2"))
                .map { QcReader.read(it, setup) as ReadResult.Value }
        QcReader.runs(values).map { run -> run.map { it.reading.value } } shouldBe listOf(listOf("10.1", "15.0"), listOf("10.2"))
    }

    private fun waits(reading: QcReading): WaitingFor = (QcReader.read(reading, setup) as ReadResult.Waits).waitingFor

    private fun code(
        test: TestId,
        parameter: String,
    ) = AnalyzerCode(MeasuredParameter(test, parameter), "g/dL", listOf("gm/dl"))

    private fun material(level: Int) =
        QcMaterial(UUID.randomUUID(), "Control", "LOT-$level", level, LocalDate.parse("2027-12-31"), at, retiredAt = null, version = 1)

    private fun target(material: QcMaterial) =
        QcTarget(
            UUID.randomUUID(),
            analyzer,
            cbc,
            "HB",
            material.id,
            BigDecimal("10"),
            BigDecimal("0.2"),
            "g/dL",
            "20 runs",
            at,
            UserId(UUID.randomUUID()),
        )

    private fun reading(
        sampleId: String,
        code: String,
        value: String,
        units: String = "g/dL",
    ) = QcReading(UUID.randomUUID(), analyzer, UUID.randomUUID(), 1, at, sampleId, code, value, units, ReadingStatus.WAITING, null)
}

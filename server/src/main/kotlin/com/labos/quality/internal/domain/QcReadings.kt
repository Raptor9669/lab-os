package com.labos.quality.internal.domain

import com.labos.catalog.TestId
import com.labos.instruments.AnalyzerCode
import com.labos.instruments.AnalyzerId
import com.labos.platform.IST
import com.labos.platform.UserId
import java.math.BigDecimal
import java.time.Instant
import java.util.UUID

/** What a QC value an analyzer sent needs before it can be recorded (REQ-QUAL-014). */
enum class WaitingFor(
    val code: String,
) {
    /** The lab hasn't said which material the analyzer's sample ID is. */
    CONTROL("control"),

    /** The analyzer's code has no approved mapping (ADR-043). */
    MAPPING("mapping"),

    /** The material was retired, or past its expiry on the day. */
    MATERIAL("material"),

    /** There is no target for the parameter and material on the analyzer. */
    TARGET("target"),

    /** The text isn't a number QC can record. */
    NUMBER("number"),

    /** The analyzer sent another unit than the target's. */
    UNIT("unit"),
    ;

    companion object {
        fun fromCode(code: String): WaitingFor = entries.first { it.code == code }
    }
}

/** Where a QC value an analyzer sent is. */
enum class ReadingStatus(
    val code: String,
) {
    WAITING("waiting"),
    RECORDED("recorded"),
    DISMISSED("dismissed"),
    ;

    companion object {
        fun fromCode(code: String): ReadingStatus = entries.first { it.code == code }
    }
}

/** A QC value an analyzer sent, as its exact text, and what became of it. */
data class QcReading(
    val id: UUID,
    val analyzerId: AnalyzerId,
    /** The instrument message it came in, and its place there. */
    val messageId: UUID,
    val record: Int,
    val receivedAt: Instant,
    val sampleId: String,
    val code: String,
    val value: String,
    val units: String,
    val status: ReadingStatus,
    val waitingFor: WaitingFor?,
) {
    companion object {
        const val MAX_DISMISSAL = 500
    }
}

/** The sample ID an analyzer sends for a control, and the material it is now. */
data class QcControlId(
    val analyzerId: AnalyzerId,
    val sampleId: String,
    val materialId: UUID,
    val updatedAt: Instant,
    val updatedBy: UserId,
) {
    companion object {
        /** One line of text, without spaces at its ends. */
        val SAMPLE_ID = Regex("""^(?=\S)[^\p{Cntrl}]{0,79}[^\p{Cntrl}\s]$""")
    }
}

/** What the lab set up for an analyzer's QC: what its sample IDs and codes mean, and its targets. */
data class QcSetup(
    val controls: Map<String, QcMaterial>,
    val codes: Map<String, List<AnalyzerCode>>,
    val targets: List<QcTarget>,
) {
    /** The target of [code]'s parameter with [material], if the lab set one. */
    fun target(
        code: AnalyzerCode,
        material: QcMaterial,
    ): QcTarget? =
        targets.firstOrNull {
            it.testId == code.parameter.testId && it.parameterCode == code.parameter.parameterCode && it.materialId == material.id
        }
}

/** What a reading turned out to be: a value to record, or what it waits for. */
sealed interface ReadResult {
    data class Value(
        val reading: QcReading,
        val testId: TestId,
        val material: QcMaterial,
        val target: QcTarget,
        val value: BigDecimal,
    ) : ReadResult

    data class Waits(
        val reading: QcReading,
        val waitingFor: WaitingFor,
    ) : ReadResult
}

/** Reads what an analyzer sent as QC, by what the lab set up and nothing else (REQ-QUAL-013). */
object QcReader {
    private val NUMBER = Regex("^[+-]?[0-9]+(\\.[0-9]+)?$")

    fun read(
        reading: QcReading,
        setup: QcSetup,
    ): ReadResult {
        val material = setup.controls[reading.sampleId.trim()] ?: return ReadResult.Waits(reading, WaitingFor.CONTROL)
        val measured = setup.codes[reading.code].orEmpty()
        if (measured.isEmpty()) return ReadResult.Waits(reading, WaitingFor.MAPPING)
        if (!material.usableOn(reading.receivedAt.atZone(IST).toLocalDate())) return ReadResult.Waits(reading, WaitingFor.MATERIAL)
        // One run of the code is QC of every test that shares it, so it is recorded for the first that has a target (ADR-144).
        val (code, target) =
            measured.firstNotNullOfOrNull { code -> setup.target(code, material)?.let { code to it } }
                ?: return ReadResult.Waits(reading, WaitingFor.TARGET)
        val text = reading.value.trim()
        val value = if (NUMBER.matches(text)) BigDecimal(text) else null
        if (value == null || !QcTarget.fits(value)) return ReadResult.Waits(reading, WaitingFor.NUMBER)
        // As a patient's result is read: no unit is the parameter's own (ADR-044).
        val units = reading.units.trim()
        if (units.isNotEmpty() && code.unitOf(units) != target.unit) return ReadResult.Waits(reading, WaitingFor.UNIT)
        return ReadResult.Value(reading, target.testId, material, target, value)
    }

    /**
     * [values] of one message as runs, in the order they came: a run is of one test, with one value
     * for each material and parameter, so a control the message has twice makes a second run.
     */
    fun runs(values: List<ReadResult.Value>): List<List<ReadResult.Value>> =
        values
            .groupBy { it.testId }
            .values
            .flatMap { ofTest ->
                val rounds = mutableListOf<MutableList<ReadResult.Value>>()
                ofTest.groupBy { it.material.id to it.target.parameterCode }.values.forEach { repeats ->
                    repeats.forEachIndexed { round, value ->
                        if (round == rounds.size) rounds += mutableListOf<ReadResult.Value>()
                        rounds[round] += value
                    }
                }
                rounds
            }
}

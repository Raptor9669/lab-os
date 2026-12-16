package com.labos.instruments.internal.domain

import com.labos.astm.ResultLine
import com.labos.catalog.TestId
import com.labos.catalog.TestVersionId
import com.labos.orders.OrderItemId
import com.labos.platform.SiteId
import com.labos.specimen.SpecimenId
import java.time.Instant
import java.util.UUID

/** A test an accepted sample carries, and the parameters the version ordered measures. */
data class AcceptedTest(
    val orderItemId: OrderItemId,
    val testVersionId: TestVersionId,
    val testId: TestId,
    val parameters: List<String>,
)

/** A sample the lab accepted (ADR-041), with its tests. */
data class AcceptedSample(
    val specimenId: SpecimenId,
    val sampleId: String,
    val siteId: SiteId,
    val acceptedAt: Instant,
    val tests: List<AcceptedTest>,
) {
    /** The codes of [mappings] for the parameters of this sample's tests: what an analyzer's order cache holds for it. */
    fun codes(mappings: List<MappedCode>): List<String> =
        mappings.filter { mapping -> test(mapping) != null }.map { it.code }.distinct()

    /** The test of this sample that [mapping]'s parameter belongs to, or null when the sample has none. */
    fun test(
        mapping: MappedCode,
    ): AcceptedTest? = tests.firstOrNull { it.testId == mapping.testId && mapping.parameterCode in it.parameters }
}

/** What became of a result an analyzer sent (REQ-INST-008, REQ-INST-009). */
enum class ResultOutcome(
    val code: String,
) {
    /** Matched to an ordered test of an accepted sample, from a live analyzer: announced. */
    RECEIVED("received"),

    /** Matched, but from an analyzer whose interface wasn't yet validated: kept, never announced. */
    HELD("held"),

    /** For a sample ID the lab doesn't know: it waits in the unmatched queue. */
    UNMATCHED("unmatched"),

    /** For a code the analyzer has no approved mapping for. */
    UNMAPPED("unmapped"),

    /** For a test the sample wasn't accepted for. */
    NOT_ORDERED("not-ordered"),

    /** A quality-control result. */
    QUALITY_CONTROL("quality-control"),

    /** Taken out of the unmatched queue by staff, as belonging to no patient's sample, with the reason. */
    DISMISSED("dismissed"),
    ;

    companion object {
        fun fromCode(code: String): ResultOutcome = entries.first { it.code == code }
    }
}

/** A result's outcome and, when it matched, the mapping and ordered test it matched. */
data class Match(
    val outcome: ResultOutcome,
    val mappingId: UUID? = null,
    val specimenId: SpecimenId? = null,
    val test: AcceptedTest? = null,
    val parameterCode: String? = null,
)

/**
 * Matches each result of an analyzer's message with what the lab ordered (ADR-043): through the
 * analyzer's approved mappings only, to an accepted sample's ordered test, and held unless the
 * analyzer was live when the message came.
 */
object ResultMatching {
    fun match(
        result: ResultLine,
        live: Boolean,
        mappings: Map<String, MappedCode>,
        sample: AcceptedSample?,
    ): Match {
        if (result.qc) return Match(ResultOutcome.QUALITY_CONTROL)
        if (sample == null) return Match(ResultOutcome.UNMATCHED)
        val mapping = mappings[result.test] ?: return Match(ResultOutcome.UNMAPPED, specimenId = sample.specimenId)
        val test = sample.test(mapping) ?: return Match(ResultOutcome.NOT_ORDERED, mapping.mappingId, sample.specimenId)
        val outcome = if (live) ResultOutcome.RECEIVED else ResultOutcome.HELD
        return Match(outcome, mapping.mappingId, sample.specimenId, test, mapping.parameterCode)
    }
}

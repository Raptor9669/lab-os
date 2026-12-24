package com.labos.specimen

import com.labos.orders.OrderItemId
import com.labos.orders.VisitId
import com.labos.platform.SiteId
import java.time.Instant

/** What is wrong with a sample the lab tests all the same (ADR-145). */
enum class SampleRemark(
    val code: String,
) {
    HAEMOLYSED("haemolysed"),
    LIPAEMIC("lipaemic"),
    ICTERIC("icteric"),

    /** Less of it than asked for. */
    LOW_VOLUME("low-volume"),

    /** Past a stability limit of one of its tests. */
    PAST_STABILITY("past-stability"),
    ;

    companion object {
        fun fromCode(code: String): SampleRemark = entries.first { it.code == code }
    }
}

/** A sample as the modules that test it see it: where it is, whose visit, its tests, and its steps so far. */
data class SpecimenSummary(
    val id: SpecimenId,
    val siteId: SiteId,
    val visitId: VisitId,
    val sampleId: String,
    val items: List<OrderItemId>,
    /** When it was collected, or null before then. */
    val collectedAt: Instant?,
    /** When the lab received it, or null before then; an aliquot keeps its first sample's (ADR-065). */
    val receivedAt: Instant?,
    /** When the lab accepted it for testing, or null before then; an aliquot's is when it was poured. */
    val acceptedAt: Instant?,
    /** When the bench rejected it, if it did: before acceptance (ADR-063) or after (ADR-102). Nothing is tested on it then. */
    val rejectedAt: Instant? = null,
    /** What was wrong with it when the lab accepted it; an aliquot has its first sample's. */
    val remarks: List<SampleRemark> = emptyList(),
)

/**
 * The current lab's samples, for the modules that test them. It checks no permission: the use case
 * or listener calling it has checked its own.
 */
interface Specimens {
    /** [specimen], or null when the lab has no such sample. */
    fun find(specimen: SpecimenId): SpecimenSummary?
}

/**
 * Work on accepted samples, kept by the modules that test them, each of which implements this.
 * Specimen tells every one when the bench rejects an accepted sample (ADR-102), inside the
 * rejection's transaction, so the work is set aside with it or the rejection fails as a whole.
 */
interface AcceptedSampleWork {
    /** Sets aside the unfinished work on [specimen], which the bench is rejecting. */
    fun setAside(specimen: SpecimenId)
}

/** Why the lab must still keep a sample (REQ-SPEC-011, ADR-147), the first that holds. */
enum class KeepReason(
    val code: String,
) {
    /** A test on it isn't validated yet. */
    TEST_UNFINISHED("test-unfinished"),

    /** A critical value measured on it hasn't been told to anyone. */
    CRITICAL_ALERT_OPEN("critical-alert-open"),

    /** Its visit's report isn't signed, or is being amended, so a signatory may ask for a repeat. */
    REPORT_UNSIGNED("report-unsigned"),
}

/**
 * What still needs a sample, said by each module that uses its results, before it is disposed of
 * (ADR-147). Specimen asks every one, for accepted and stored samples only: a rejected one is needed
 * by nobody. It checks no permission: the use case asking has checked its own.
 */
interface SampleNeeds {
    /** Those of [samples], each with its visit, that are still needed, and why. */
    fun of(samples: Map<SpecimenId, VisitId>): Map<SpecimenId, KeepReason>
}

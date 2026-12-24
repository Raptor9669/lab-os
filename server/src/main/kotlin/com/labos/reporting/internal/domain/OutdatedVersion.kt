package com.labos.reporting.internal.domain

import com.labos.platform.FieldError
import com.labos.platform.InvalidInput
import com.labos.platform.UserId
import com.labos.reporting.ReportVersionId
import java.time.Instant

/** Why a signed version no longer says what the lab's records say (REQ-REPT-033). */
enum class OutdatedReason(
    val code: String,
) {
    /** The patient's name, sex or birth date was corrected after it was signed (ADR-103). */
    PATIENT_DETAILS("patient_details"),

    /** It shows earlier results of a record that an undone merge took back (ADR-059). */
    EARLIER_RESULTS("earlier_results"),

    /** Its results were read against a reference range the lab has since corrected (ADR-145). */
    REFERENCE_RANGES("reference_ranges"),
}

/** A signed version checked against the lab's records after they changed, and what a signatory decided about it. */
data class OutdatedVersion(
    val versionId: ReportVersionId,
    /** What no longer agrees; empty once it all does again. */
    val reasons: Set<OutdatedReason>,
    /** When it last stopped agreeing. */
    val foundAt: Instant,
    val version: Int,
    /** Null until a signatory decides that it stands as signed. */
    val kept: Kept? = null,
) {
    /** A signatory's decision not to amend it, and why. */
    data class Kept(
        val reason: String,
        val at: Instant,
        val by: UserId,
    ) {
        override fun toString(): String = "Kept(at=$at, by=$by)"

        companion object {
            /** A decision for the reason [entered], which must say something, in at most [MAX_REASON] characters. */
            fun of(
                entered: String,
                at: Instant,
                by: UserId,
            ): Kept {
                val reason = entered.trim()
                when {
                    reason.isEmpty() -> throw InvalidKeptReason(listOf(FieldError("reason", "Required")))
                    reason.length > MAX_REASON -> throw InvalidKeptReason(listOf(FieldError("reason", "Size")))
                }
                return Kept(reason, at, by)
            }
        }
    }

    /**
     * This after the records changed at [at], when of the reasons [checked] those [found] hold. A
     * version kept as signed is listed again only by a later change that leaves it wrong: hearing
     * of a change twice, or one that puts something right, undoes no decision.
     */
    fun rechecked(
        checked: Set<OutdatedReason>,
        found: Set<OutdatedReason>,
        at: Instant,
    ): OutdatedVersion {
        if (kept != null && (found.isEmpty() || !at.isAfter(kept.at))) return this
        val now = if (kept == null) reasons - checked + found else found
        val since = if ((now - reasons).isNotEmpty() || kept != null) at else foundAt
        return if (now == reasons && kept == null) this else copy(reasons = now, foundAt = since, version = version + 1, kept = null)
    }

    fun keptAsSigned(kept: Kept): OutdatedVersion = copy(kept = kept, version = version + 1)

    companion object {
        private const val MAX_REASON = 500
    }
}

/** Whether the patient reads the same on this signed version as on [now], the report as it would print now. */
fun ReportModel.hasPatientOf(now: ReportModel): Boolean =
    patient.name == now.patient.name && patient.sex == now.patient.sex && patient.age == now.patient.age

/**
 * Whether every earlier result this signed version shows is still among those [now] shows for the
 * same test. A test sent back to the bench since isn't on [now], and is left to its next version.
 */
fun ReportModel.hasEarlierResultsOf(now: ReportModel): Boolean {
    val current = now.tests.associateBy { it.sampleId to it.name }
    return tests.all { signed -> current[signed.sampleId to signed.name]?.let { it.columns().containsAll(signed.columns()) } ?: true }
}

/** Each earlier result of a test, as its column prints: the date, and every line's value. */
private fun ReportModel.Test.columns(): List<Pair<String, Map<String, String>>> =
    earlier.mapIndexed { index, date -> date to lines.associate { it.name to it.earlier.getOrElse(index) { "" } } }

/** A signed version is kept as it is for a reason, of 1 to 500 characters. */
class InvalidKeptReason(
    errors: List<FieldError>,
) : InvalidInput("REPORTING_KEPT_REASON_INVALID", "Say why the report stands as signed", errors)

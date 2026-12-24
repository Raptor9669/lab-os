package com.labos.identity.internal.app

import com.labos.identity.PatientId
import com.labos.identity.internal.IdentityFeatures
import com.labos.identity.internal.IdentityPermissions
import com.labos.identity.internal.db.PatientRepository
import com.labos.identity.internal.domain.LabReference
import com.labos.identity.internal.domain.MatchScore
import com.labos.identity.internal.domain.MatchScorer
import com.labos.identity.internal.domain.Patient
import com.labos.identity.internal.domain.PatientForm
import com.labos.identity.internal.domain.PatientPage
import com.labos.identity.internal.domain.PatientQuery
import com.labos.identity.internal.domain.PatientSummary
import com.labos.identity.internal.domain.SearchCursor
import com.labos.platform.Entitlements
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import com.labos.platform.todayInIst
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/** A likely or possible duplicate of a registration, with what the desk sees of it. */
data class PatientMatch(
    val patient: PatientSummary,
    val score: MatchScore,
)

/**
 * Finds the current lab's patients: by ID, by lab reference, by search, and as likely duplicates
 * of a registration. Search and matching are the patient index, which LIS plans include.
 */
@Service
internal class FindPatients(
    private val entitlements: Entitlements,
    private val policy: Policy,
    private val patients: PatientRepository,
    private val scorer: MatchScorer,
    private val properties: IdentityProperties,
    private val clock: Clock,
) {
    /**
     * The patient, or [ResourceNotFound] when the lab has no such patient. Every plan opens
     * patients: the privacy kit's screens are about one (ADR-036).
     */
    @Transactional(readOnly = true)
    fun get(id: PatientId): Patient {
        policy.require(IdentityPermissions.VIEW, Purpose.CARE)
        return patients.findById(id) ?: throw ResourceNotFound("patient")
    }

    /** The patient the lab's own LIS knows as [entered], in any letter case, on every plan (ADR-036). */
    @Transactional(readOnly = true)
    fun withLabReference(entered: String): PatientSummary? {
        policy.require(IdentityPermissions.VIEW, Purpose.CARE)
        return patients.summaryByLabReference(LabReference.of(entered))
    }

    /** One page of the patients [query] finds, after the page [cursor] came with. */
    @Transactional(readOnly = true)
    fun search(
        query: String,
        cursor: String?,
        limit: Int,
    ): PatientPage {
        require(limit in 1..MAX_PAGE_SIZE) { "A page has 1 to $MAX_PAGE_SIZE patients" }
        entitlements.requireReadable(IdentityFeatures.PATIENTS)
        policy.require(IdentityPermissions.VIEW, Purpose.CARE)
        return patients.search(PatientQuery.of(query), cursor?.let(SearchCursor::decode), limit)
    }

    /** The lab's patients who may be the person [form] describes, most likely first. Nothing is merged. */
    @Transactional(readOnly = true)
    fun matches(form: PatientForm): List<PatientMatch> {
        entitlements.require(IdentityFeatures.PATIENTS)
        policy.require(IdentityPermissions.VIEW, Purpose.CARE)
        val details = form.toDetails(clock.todayInIst())
        val scores = scorer.matches(details, patients.matchCandidates(details, properties.matching))
        val summaries = patients.summaries(scores.map { it.patientId })
        return scores.mapNotNull { score -> summaries[score.patientId]?.let { PatientMatch(it, score) } }
    }

    companion object {
        const val MAX_PAGE_SIZE = 50
    }
}

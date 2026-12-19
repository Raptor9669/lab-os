package com.labos.specimen.internal.app

import com.labos.orders.VisitId
import com.labos.orders.VisitSummary
import com.labos.orders.Visits
import com.labos.platform.Entitlements
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import com.labos.platform.StaffNames
import com.labos.platform.UserId
import com.labos.specimen.SpecimenId
import com.labos.specimen.internal.SpecimenFeatures
import com.labos.specimen.internal.SpecimenPermissions
import com.labos.specimen.internal.db.SpecimenRepository
import com.labos.specimen.internal.domain.InvalidSpecimenQuery
import com.labos.specimen.internal.domain.SampleId
import com.labos.specimen.internal.domain.Specimen
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** A sample with what its screens show besides: its visit, with the patient and tests, and who recorded each step. */
internal data class SpecimenDetails(
    val specimen: Specimen,
    val visit: VisitSummary,
    val staffNames: Map<UserId, String>,
) {
    /** The visit's items the sample carries, in the visit's order. */
    val tests: List<VisitSummary.Item> get() = visit.items.filter { it.id in specimen.items }
}

/** The current lab's samples, at the sites the staff member works at: a sample elsewhere is no sample to them. */
@Service
internal class FindSpecimens(
    private val entitlements: Entitlements,
    private val policy: Policy,
    private val specimens: SpecimenRepository,
    private val visits: Visits,
    private val names: StaffNames,
) {
    @Transactional(readOnly = true)
    fun get(id: SpecimenId): SpecimenDetails {
        allowed()
        val specimen = specimens.find(id)?.takeIf(::visible) ?: throw ResourceNotFound("sample")
        return details(listOf(specimen)).single()
    }

    /** [visit]'s samples, in the order of draw; or the sample with [sampleId] as staff typed or scanned it (REQ-SPEC-004). */
    @Transactional(readOnly = true)
    fun search(
        visit: VisitId?,
        sampleId: String?,
    ): List<SpecimenDetails> {
        allowed()
        val found =
            when {
                visit != null && sampleId == null -> specimens.ofVisit(visit)
                visit == null && sampleId != null -> listOfNotNull(specimens.find(parse(sampleId)))
                else -> throw InvalidSpecimenQuery()
            }
        return details(found.filter(::visible))
    }

    /** [specimens] as their screens show them; also for samples just made or moved on. */
    @Transactional(readOnly = true)
    fun details(specimens: List<Specimen>): List<SpecimenDetails> {
        if (specimens.isEmpty()) return emptyList()
        val visitsById = specimens.map { it.visitId }.distinct().associateWith { checkNotNull(visits.find(it)) { "No visit $it" } }
        val staff =
            specimens.flatMap {
                listOfNotNull(
                    it.labelled.by,
                    it.collected?.by,
                    it.received?.by,
                    it.accepted?.by,
                    it.rejection?.rejected?.by,
                    it.rejection?.settled?.by,
                    it.rejection?.message?.sent?.by,
                    it.storage?.stored?.by,
                    it.disposal?.disposed?.by,
                )
            }
        val staffNames = names.of(staff.toSet())
        return specimens.map { SpecimenDetails(it, visitsById.getValue(it.visitId), staffNames) }
    }

    private fun parse(sampleId: String): SampleId =
        when (val parsed = SampleId.parse(sampleId, "sampleId")) {
            is SampleId.Result.Parsed -> parsed.id
            is SampleId.Result.Refused -> throw InvalidSpecimenQuery(listOf(parsed.error))
        }

    private fun allowed() {
        entitlements.require(SpecimenFeatures.SAMPLES)
        policy.require(SpecimenPermissions.VIEW_SAMPLES, Purpose.CARE)
    }

    private fun visible(specimen: Specimen): Boolean = policy.allows(SpecimenPermissions.VIEW_SAMPLES, specimen.siteId)
}

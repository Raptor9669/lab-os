package com.labos.orders.internal.app

import com.labos.identity.PatientId
import com.labos.identity.Patients
import com.labos.orders.VisitId
import com.labos.orders.internal.OrdersFeatures
import com.labos.orders.internal.OrdersPermissions
import com.labos.orders.internal.db.ReferrerCorrectionRepository
import com.labos.orders.internal.db.VisitRepository
import com.labos.orders.internal.domain.ReferrerCorrection
import com.labos.orders.internal.domain.Visit
import com.labos.platform.Entitlements
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import com.labos.platform.SiteDetails
import com.labos.platform.SiteId
import com.labos.platform.Sites
import com.labos.platform.StaffNames
import com.labos.platform.UserId
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** A visit with what its screen shows besides: the site, who made it, and, for one visit, its referrer's corrections. */
internal data class VisitDetails(
    val visit: Visit,
    val site: SiteDetails?,
    val createdByName: String?,
    val corrections: List<CorrectionShown> = emptyList(),
    /** The names of who entered and reviewed a back-entered visit (ADR-092). */
    val backEntryNames: Map<UserId, String> = emptyMap(),
)

/** A correction of the visit's referring doctor, with the name of who made it (ADR-074). */
internal data class CorrectionShown(
    val correction: ReferrerCorrection,
    val correctedByName: String?,
)

/**
 * The current lab's visits, at the sites the staff member works at: a visit elsewhere is no
 * visit to them.
 */
@Service
internal class FindVisits(
    private val entitlements: Entitlements,
    private val policy: Policy,
    private val visits: VisitRepository,
    private val sites: Sites,
    private val names: StaffNames,
    private val patients: Patients,
    private val corrections: ReferrerCorrectionRepository,
) {
    @Transactional(readOnly = true)
    fun get(id: VisitId): VisitDetails {
        entitlements.require(OrdersFeatures.VISITS)
        policy.require(OrdersPermissions.VIEW_VISITS, Purpose.CARE)
        val visit = visits.find(id)?.takeIf { policy.allows(OrdersPermissions.VIEW_VISITS, it.siteId) } ?: throw ResourceNotFound("visit")
        val corrected = corrections.ofVisit(id)
        val correctors = names.of(corrected.map { it.correctedBy }.toSet())
        return details(listOf(visit)).single().copy(corrections = corrected.map { CorrectionShown(it, correctors[it.correctedBy]) })
    }

    /** The latest visits of the person [patient] is, on any of their records (ADR-059), newest first. */
    @Transactional(readOnly = true)
    fun ofPatient(patient: PatientId): List<VisitDetails> {
        entitlements.require(OrdersFeatures.VISITS)
        policy.require(OrdersPermissions.VIEW_VISITS, Purpose.CARE)
        val records = patients.records(patient)?.all ?: setOf(patient)
        return details(visits.ofPatients(records, LATEST).filter { policy.allows(OrdersPermissions.VIEW_VISITS, it.siteId) })
    }

    /** [visits] as their screen shows them; also for a visit just made. */
    @Transactional(readOnly = true)
    fun details(visits: List<Visit>): List<VisitDetails> {
        val siteDetails: Map<SiteId, SiteDetails?> = visits.map { it.siteId }.distinct().associateWith(sites::find)
        val people = visits.flatMap { listOfNotNull(it.createdBy, it.backEntry?.recordedBy, it.backEntry?.reviewedBy) }
        val staff: Map<UserId, String> = names.of(people.toSet())
        return visits.map { visit ->
            val backEntryStaff = listOfNotNull(visit.backEntry?.recordedBy, visit.backEntry?.reviewedBy)
            VisitDetails(
                visit,
                siteDetails[visit.siteId],
                visit.createdBy?.let(staff::get),
                backEntryNames =
                    staff.filterKeys {
                        it in
                            backEntryStaff
                    },
            )
        }
    }

    private companion object {
        /** The most visits a patient's list shows. */
        const val LATEST = 50
    }
}

package com.labos.orders.internal.app

import com.labos.catalog.CollectionTiming
import com.labos.catalog.TestVersionId
import com.labos.catalog.Tests
import com.labos.identity.PatientId
import com.labos.identity.Patients
import com.labos.orders.VisitId
import com.labos.orders.internal.OrdersFeatures
import com.labos.orders.internal.OrdersPermissions
import com.labos.orders.internal.db.PregnancyCorrectionRepository
import com.labos.orders.internal.db.RateCardCorrectionRepository
import com.labos.orders.internal.db.ReferrerCorrectionRepository
import com.labos.orders.internal.db.VisitMoveRepository
import com.labos.orders.internal.db.VisitRepository
import com.labos.orders.internal.domain.PregnancyCorrection
import com.labos.orders.internal.domain.RateCardCorrection
import com.labos.orders.internal.domain.ReferrerCorrection
import com.labos.orders.internal.domain.Visit
import com.labos.orders.internal.domain.VisitMove
import com.labos.platform.Entitlements
import com.labos.platform.IST
import com.labos.platform.Listing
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
import java.time.LocalDate

/** A visit with what its screen shows besides: the site, who made it, and, for one visit, its corrections. */
internal data class VisitDetails(
    val visit: Visit,
    val site: SiteDetails?,
    val createdByName: String?,
    val corrections: List<CorrectionShown> = emptyList(),
    val pregnancyCorrections: List<PregnancyCorrectionShown> = emptyList(),
    val moves: List<MoveShown> = emptyList(),
    val rateCardCorrections: List<RateCardCorrectionShown> = emptyList(),
    /** The names of who entered and reviewed a back-entered visit (ADR-092). */
    val backEntryNames: Map<UserId, String> = emptyMap(),
    /** What the patient does before each test version's sample, for those that ask something (ADR-148). */
    val preparations: Map<TestVersionId, String> = emptyMap(),
    /** When each test version's sample is taken, for those where it matters. */
    val timings: Map<TestVersionId, CollectionTiming> = emptyMap(),
)

/** A correction of the visit's referring doctor, with the name of who made it (ADR-074). */
internal data class CorrectionShown(
    val correction: ReferrerCorrection,
    val correctedByName: String?,
)

/** A correction of what the visit records of a pregnancy, with the name of who made it (ADR-110). */
internal data class PregnancyCorrectionShown(
    val correction: PregnancyCorrection,
    val correctedByName: String?,
)

/** A correction of the visit's rate card, with the name of who made it (ADR-153). */
internal data class RateCardCorrectionShown(
    val correction: RateCardCorrection,
    val correctedByName: String?,
)

/** A move of the visit from the wrong patient, with the name of who made it (ADR-141). */
internal data class MoveShown(
    val move: VisitMove,
    val movedByName: String?,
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
    private val pregnancyCorrections: PregnancyCorrectionRepository,
    private val moves: VisitMoveRepository,
    private val rateCardCorrections: RateCardCorrectionRepository,
    private val tests: Tests,
) {
    @Transactional(readOnly = true)
    fun get(id: VisitId): VisitDetails {
        entitlements.requireReadable(OrdersFeatures.VISITS)
        policy.require(OrdersPermissions.VIEW_VISITS, Purpose.CARE)
        val visit = visits.find(id)?.takeIf { policy.allows(OrdersPermissions.VIEW_VISITS, it.siteId) } ?: throw ResourceNotFound("visit")
        val corrected = corrections.ofVisit(id)
        val pregnancies = pregnancyCorrections.ofVisit(id)
        val moved = moves.ofVisit(id)
        val repriced = rateCardCorrections.ofVisit(id)
        val correctors =
            names.of(
                buildSet {
                    corrected.mapTo(this) { it.correctedBy }
                    pregnancies.mapTo(this) { it.correctedBy }
                    moved.mapTo(this) { it.movedBy }
                    repriced.mapTo(this) { it.correctedBy }
                },
            )
        return details(listOf(visit)).single().copy(
            corrections = corrected.map { CorrectionShown(it, correctors[it.correctedBy]) },
            pregnancyCorrections = pregnancies.map { PregnancyCorrectionShown(it, correctors[it.correctedBy]) },
            moves = moved.map { MoveShown(it, correctors[it.movedBy]) },
            rateCardCorrections = repriced.map { RateCardCorrectionShown(it, correctors[it.correctedBy]) },
        )
    }

    /** The latest visits of the person [patient] is, on any of their records (ADR-059), newest first. */
    @Transactional(readOnly = true)
    fun ofPatient(patient: PatientId): Listing<VisitDetails> {
        entitlements.requireReadable(OrdersFeatures.VISITS)
        policy.require(OrdersPermissions.VIEW_VISITS, Purpose.CARE)
        val records = patients.records(patient)?.all ?: setOf(patient)
        return Listing.first(LATEST) { visits.ofPatients(records, it) }.map { found ->
            details(found.filter { policy.allows(OrdersPermissions.VIEW_VISITS, it.siteId) })
        }
    }

    /** The visits registered at [site] on [day], in India, newest first, at most [DAY_LISTED] (REQ-ORDR-023). */
    @Transactional(readOnly = true)
    fun ofDay(
        site: SiteId,
        day: LocalDate,
    ): Listing<VisitDetails> {
        entitlements.requireReadable(OrdersFeatures.VISITS)
        policy.require(OrdersPermissions.VIEW_VISITS, Purpose.CARE, site)
        val start = day.atStartOfDay(IST).toInstant()
        val end = day.plusDays(1).atStartOfDay(IST).toInstant()
        return Listing.first(DAY_LISTED) { visits.registeredAt(site, start, end, it) }.map(::details)
    }

    /** [visits] as their screen shows them; also for a visit just made. */
    @Transactional(readOnly = true)
    fun details(visits: List<Visit>): List<VisitDetails> {
        val siteDetails: Map<SiteId, SiteDetails?> = visits.map { it.siteId }.distinct().associateWith(sites::find)
        val people = visits.flatMap { listOfNotNull(it.createdBy, it.backEntry?.recordedBy, it.backEntry?.reviewedBy) }
        val staff: Map<UserId, String> = names.of(people.toSet())
        val versions = visits.flatMap { visit -> visit.items.map { it.testVersionId } }.toSet()
        val preparations = tests.preparations(versions)
        val timings = tests.timings(versions)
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
                preparations = preparations,
                timings = timings,
            )
        }
    }

    private companion object {
        /** The most visits a patient's list shows. */
        const val LATEST = 50

        /** The most visits a day's list shows: more than a site registers in one. */
        const val DAY_LISTED = 500
    }
}

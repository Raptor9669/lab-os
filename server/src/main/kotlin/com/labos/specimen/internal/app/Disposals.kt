package com.labos.specimen.internal.app

import com.labos.catalog.Tube
import com.labos.platform.ActorContext
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.Entitlements
import com.labos.platform.FieldError
import com.labos.platform.Listing
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import com.labos.platform.SiteId
import com.labos.platform.Sites
import com.labos.platform.nowMicros
import com.labos.specimen.KeepReason
import com.labos.specimen.SampleNeeds
import com.labos.specimen.SpecimenId
import com.labos.specimen.internal.SpecimenFeatures
import com.labos.specimen.internal.SpecimenPermissions
import com.labos.specimen.internal.db.SpecimenRepository
import com.labos.specimen.internal.db.StorageRepository
import com.labos.specimen.internal.domain.InvalidRetention
import com.labos.specimen.internal.domain.NotDisposable
import com.labos.specimen.internal.domain.RetentionDays
import com.labos.specimen.internal.domain.SampleStillNeeded
import com.labos.specimen.internal.domain.Specimen
import com.labos.specimen.internal.domain.SpecimenStatus
import com.labos.specimen.internal.domain.Step
import com.labos.specimen.internal.domain.WasteCategory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/**
 * How long each tube type is kept, and the disposal of samples by their biomedical waste category
 * (REQ-SPEC-011, ADR-064).
 */
@Service
internal class Disposals(
    private val entitlements: Entitlements,
    private val policy: Policy,
    private val sites: Sites,
    private val specimens: SpecimenRepository,
    private val storage: StorageRepository,
    private val findSpecimens: FindSpecimens,
    private val needs: List<SampleNeeds>,
    private val auditLog: AuditLog,
    private val clock: Clock,
) {
    /** Every tube type, with the days the lab keeps its samples, or null when it keeps them until disposed of. */
    @Transactional(readOnly = true)
    fun retention(): Map<Tube, Int?> {
        allowed(SpecimenPermissions.VIEW_SAMPLES)
        val set = storage.retention()
        return Tube.entries.associateWith { set[it] }
    }

    /** Sets the days of each tube type in [days]; those left out keep theirs. */
    @Transactional
    fun setRetention(days: List<Pair<Tube, Int?>>): Map<Tube, Int?> {
        allowed(SpecimenPermissions.MANAGE_RACKS)
        val errors =
            days.withIndex().mapNotNull { (index, entry) ->
                when {
                    days.indexOfFirst { it.first == entry.first } != index -> FieldError("items[$index].tube", "Duplicate")
                    !RetentionDays.valid(entry.second) -> FieldError("items[$index].days", "Range")
                    else -> null
                }
            }
        if (errors.isNotEmpty()) throw InvalidRetention(errors)
        storage.setRetention(days.toMap(), Step(clock.nowMicros(), ActorContext.current().userId))
        auditLog.record(
            AuditEntry(
                "specimen.retention.set",
                "specimen.retention",
                null,
                Purpose.CARE,
                detail = days.associate { (tube, kept) -> tube.code to (kept ?: 0) },
            ),
        )
        return retention()
    }

    /**
     * The stored samples past their tube type's days at [site], or every site the staff member disposes
     * at, longest stored first, each with why it must still be kept, if it must.
     */
    @Transactional(readOnly = true)
    fun due(site: SiteId?): Listing<SpecimenDetails> {
        allowed(SpecimenPermissions.DISPOSE)
        val visible = sites.all().map { it.id }.filter { (site == null || it == site) && policy.allows(SpecimenPermissions.DISPOSE, it) }
        if (visible.isEmpty()) return Listing.none()
        return Listing.first(MAX_LISTED) { storage.due(visible, clock.instant(), it) }.map { due ->
            val found = due.mapNotNull(specimens::find)
            val kept = keptFor(found)
            findSpecimens.details(found).map { it.copy(keptFor = kept[it.specimen.id]) }
        }
    }

    /**
     * Disposes of [ids] into [category], all or none; those already disposed of stay as they are.
     * A sample still needed is refused (ADR-147): one with a test to validate, a critical value nobody
     * was told of, or a report to sign. The bench finishes that, or rejects the sample.
     */
    @Transactional
    fun dispose(
        ids: List<SpecimenId>,
        category: WasteCategory,
    ): List<Specimen> {
        allowed(SpecimenPermissions.DISPOSE)
        val held =
            ids.map { id ->
                specimens.lockAndFind(id)?.takeIf { policy.allows(SpecimenPermissions.DISPOSE, it.siteId) }
                    ?: throw ResourceNotFound("sample")
            }
        val toDispose = held.filter { it.status != SpecimenStatus.DISPOSED }
        checkDisposable(toDispose, ids)
        if (toDispose.isNotEmpty()) {
            storage.dispose(toDispose.map { it.id }, category, Step(clock.nowMicros(), ActorContext.current().userId))
            toDispose.forEach { specimen ->
                specimens.update(specimen.copy(status = SpecimenStatus.DISPOSED))
                auditLog.record(
                    AuditEntry(
                        "specimen.sample.disposed",
                        "specimen.specimen",
                        specimen.id.value,
                        Purpose.CARE,
                        detail = mapOf("sampleId" to specimen.sampleId.value, "category" to category.code),
                    ),
                )
            }
        }
        return ids.map { checkNotNull(specimens.find(it)) }
    }

    /** Refuses [samples] unless all can go, naming each that can't by its place in [ids], as the request sent them. */
    private fun checkDisposable(
        samples: List<Specimen>,
        ids: List<SpecimenId>,
    ) {
        fun errors(reasons: Map<SpecimenId, String>) =
            ids.withIndex().mapNotNull { (index, id) -> reasons[id]?.let { FieldError("specimenIds[$index]", it) } }

        val others = samples.filter { it.status !in DISPOSABLE }
        if (others.isNotEmpty()) throw NotDisposable(errors(others.associate { it.id to NOT_DISPOSABLE }))
        val kept = keptFor(samples)
        kept.values.minOrNull()?.let { first -> throw SampleStillNeeded(first, errors(kept.mapValues { it.value.code })) }
    }

    /** Those of [samples] still needed, and the first reason why. A rejected sample's work was set aside with it (ADR-102). */
    private fun keptFor(samples: List<Specimen>): Map<SpecimenId, KeepReason> {
        val usable = samples.filter { it.status in USABLE }.associate { it.id to it.visitId }
        if (usable.isEmpty()) return emptyMap()
        return needs
            .flatMap { it.of(usable).entries }
            .groupBy({ it.key }, { it.value })
            .mapValues { (_, reasons) -> reasons.min() }
    }

    private fun allowed(permission: String) {
        entitlements.require(SpecimenFeatures.SAMPLES)
        policy.require(permission, Purpose.CARE)
    }

    private companion object {
        const val MAX_LISTED = 200
        const val NOT_DISPOSABLE = "not-disposable"
        val USABLE = setOf(SpecimenStatus.ACCEPTED, SpecimenStatus.STORED)
        val DISPOSABLE = USABLE + SpecimenStatus.REJECTED
    }
}

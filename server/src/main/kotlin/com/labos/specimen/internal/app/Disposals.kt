package com.labos.specimen.internal.app

import com.labos.catalog.Tube
import com.labos.platform.ActorContext
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.Entitlements
import com.labos.platform.FieldError
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import com.labos.platform.SiteId
import com.labos.platform.Sites
import com.labos.platform.nowMicros
import com.labos.specimen.AcceptedSampleWork
import com.labos.specimen.SpecimenId
import com.labos.specimen.internal.SpecimenFeatures
import com.labos.specimen.internal.SpecimenPermissions
import com.labos.specimen.internal.db.SpecimenRepository
import com.labos.specimen.internal.db.StorageRepository
import com.labos.specimen.internal.domain.InvalidRetention
import com.labos.specimen.internal.domain.NotDisposable
import com.labos.specimen.internal.domain.RetentionDays
import com.labos.specimen.internal.domain.Specimen
import com.labos.specimen.internal.domain.SpecimenStatus
import com.labos.specimen.internal.domain.Step
import com.labos.specimen.internal.domain.TestsPending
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
    private val acceptedWork: List<AcceptedSampleWork>,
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

    /** The stored samples past their tube type's days at [site], or every site the staff member disposes at, longest stored first. */
    @Transactional(readOnly = true)
    fun due(site: SiteId?): List<SpecimenDetails> {
        allowed(SpecimenPermissions.DISPOSE)
        val visible = sites.all().map { it.id }.filter { (site == null || it == site) && policy.allows(SpecimenPermissions.DISPOSE, it) }
        if (visible.isEmpty()) return emptyList()
        val due = storage.due(visible, clock.instant(), MAX_LISTED)
        val found = due.mapNotNull(specimens::find).associateBy { it.id }
        return findSpecimens.details(due.mapNotNull(found::get))
    }

    /**
     * Disposes of [ids] into [category], all or none; those already disposed of stay as they are.
     * A sample with a test still to validate is refused: the bench finishes the test, or rejects
     * the sample.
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
        if (toDispose.any { it.status !in DISPOSABLE }) throw NotDisposable()
        // A rejected sample's work was set aside with it (ADR-102); any other is kept while a test still needs it.
        if (toDispose.any { specimen -> acceptedWork.any { it.unfinished(specimen.id) } }) throw TestsPending()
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

    private fun allowed(permission: String) {
        entitlements.require(SpecimenFeatures.SAMPLES)
        policy.require(permission, Purpose.CARE)
    }

    private companion object {
        const val MAX_LISTED = 200
        val DISPOSABLE = setOf(SpecimenStatus.ACCEPTED, SpecimenStatus.STORED, SpecimenStatus.REJECTED)
    }
}

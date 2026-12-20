package com.labos.specimen.internal.app

import com.labos.orders.OrderItems
import com.labos.platform.ActorContext
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.Entitlements
import com.labos.platform.Ids
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import com.labos.platform.TenantContext
import com.labos.platform.nowMicros
import com.labos.specimen.AcceptedSampleWork
import com.labos.specimen.SpecimenId
import com.labos.specimen.events.SpecimenRejected
import com.labos.specimen.internal.SpecimenFeatures
import com.labos.specimen.internal.SpecimenPermissions
import com.labos.specimen.internal.db.RejectionRepository
import com.labos.specimen.internal.db.SpecimenRepository
import com.labos.specimen.internal.domain.NotReceived
import com.labos.specimen.internal.domain.RecollectionSettled
import com.labos.specimen.internal.domain.RecollectionStatus
import com.labos.specimen.internal.domain.Rejection
import com.labos.specimen.internal.domain.RejectionNote
import com.labos.specimen.internal.domain.RejectionReason
import com.labos.specimen.internal.domain.SampleAlreadyAccepted
import com.labos.specimen.internal.domain.SampleRef
import com.labos.specimen.internal.domain.Specimen
import com.labos.specimen.internal.domain.SpecimenStatus
import com.labos.specimen.internal.domain.Step
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/**
 * Rejects received samples, and accepted ones whose tests are still at the bench (ADR-102), and
 * settles the recollection task each rejection opens (REQ-SPEC-006, REQ-SPEC-007, ADR-063): by
 * labelling a new sample for it, or by closing it with a note.
 */
@Service
internal class Rejections(
    private val entitlements: Entitlements,
    private val policy: Policy,
    private val specimens: SpecimenRepository,
    private val rejections: RejectionRepository,
    private val sampleIds: SampleIdIssuer,
    private val orderItems: OrderItems,
    private val acceptedWork: List<AcceptedSampleWork>,
    private val auditLog: AuditLog,
    private val events: ApplicationEventPublisher,
    private val clock: Clock,
) {
    /**
     * Rejects a received or accepted sample for [reason], now, by the staff member; a sample already
     * rejected stays as it is. An accepted sample's tests go back to ordered and the work on it is
     * set aside, unless a test is past the bench, which refuses it (ADR-102).
     */
    @Transactional
    fun reject(
        id: SpecimenId,
        reason: RejectionReason,
        note: String?,
    ): Specimen {
        val specimen = held(id, SpecimenPermissions.ACCEPT)
        val kept = RejectionNote.of(note, required = false)
        when (specimen.status) {
            SpecimenStatus.REJECTED -> return specimen
            SpecimenStatus.DISPOSED -> if (specimen.rejection != null) return specimen else throw SampleAlreadyAccepted()
            SpecimenStatus.STORED -> throw SampleAlreadyAccepted()
            SpecimenStatus.RECEIVED, SpecimenStatus.ACCEPTED -> Unit
            SpecimenStatus.LABELLED, SpecimenStatus.COLLECTED -> throw NotReceived()
        }
        val afterAcceptance = specimen.status == SpecimenStatus.ACCEPTED
        if (afterAcceptance) {
            orderItems.awaitRecollection(specimen.items)
            acceptedWork.forEach { it.setAside(specimen.id) }
        }
        val rejection = Rejection(specimen.id, reason, kept, Step(clock.nowMicros(), ActorContext.current().userId))
        rejections.insert(rejection)
        val rejected = specimen.copy(status = SpecimenStatus.REJECTED, rejection = rejection)
        specimens.update(rejected)
        audit(
            "specimen.sample.rejected",
            rejected,
            mapOf("sampleId" to rejected.sampleId.value, "reason" to reason.code, "afterAcceptance" to afterAcceptance),
        )
        events.publishEvent(
            SpecimenRejected(
                Ids.new(),
                TenantContext.current(),
                rejection.rejected.at,
                rejected.id,
                rejected.siteId,
                rejected.visitId,
                reason.code,
            ),
        )
        return rejected
    }

    /**
     * Labels a new sample for rejected sample [id]: for its visit and site, with the site's next sample
     * ID, the same tube and tests, and the visit's next place. Recollecting again returns that sample.
     */
    @Transactional
    fun recollect(id: SpecimenId): Specimen {
        val rejected = held(id, SpecimenPermissions.MAKE_LABELS)
        val rejection = rejected.rejection ?: throw ResourceNotFound("sample")
        when (rejection.task) {
            RecollectionStatus.RECOLLECTED -> return checkNotNull(specimens.find(checkNotNull(rejection.recollectedAs).id))
            RecollectionStatus.CLOSED -> throw RecollectionSettled()
            RecollectionStatus.OPEN -> Unit
        }
        specimens.lockVisit(rejected.visitId)
        val now = Step(clock.nowMicros(), ActorContext.current().userId)
        val sample =
            Specimen(
                id = SpecimenId(Ids.new()),
                siteId = rejected.siteId,
                sampleId = sampleIds.draw(rejected.siteId, 1, now.at).single(),
                visitId = rejected.visitId,
                position = specimens.nextPosition(rejected.visitId),
                tube = rejected.tube,
                items = rejected.items,
                status = SpecimenStatus.LABELLED,
                labelled = now,
            )
        specimens.insert(listOf(sample))
        rejections.settle(rejection.recollected(SampleRef(sample.id, sample.sampleId), now))
        audit(
            "specimen.sample.labelled",
            sample,
            mapOf(
                "sampleId" to sample.sampleId.value,
                "visit" to sample.visitId.value,
                "tube" to sample.tube.code,
                "recollectionOf" to rejected.id.value,
            ),
        )
        audit("specimen.recollection.made", rejected, mapOf("sampleId" to rejected.sampleId.value, "recollectedAs" to sample.id.value))
        return checkNotNull(specimens.find(sample.id))
    }

    /** Closes rejected sample [id]'s task without a recollection, for [note]; a task already closed stays as it is. */
    @Transactional
    fun close(
        id: SpecimenId,
        note: String?,
    ): Specimen {
        val rejected = held(id, SpecimenPermissions.MAKE_LABELS)
        val rejection = rejected.rejection ?: throw ResourceNotFound("sample")
        val kept = checkNotNull(RejectionNote.of(note, required = true))
        when (rejection.task) {
            RecollectionStatus.CLOSED -> return rejected
            RecollectionStatus.RECOLLECTED -> throw RecollectionSettled()
            RecollectionStatus.OPEN -> Unit
        }
        val closed = rejection.closed(kept, Step(clock.nowMicros(), ActorContext.current().userId))
        rejections.settle(closed)
        audit("specimen.recollection.closed", rejected, mapOf("sampleId" to rejected.sampleId.value))
        return rejected.copy(rejection = closed)
    }

    /** Sample [id], held still until the transaction ends, if it is at a site where the staff member has [permission]. */
    private fun held(
        id: SpecimenId,
        permission: String,
    ): Specimen {
        entitlements.require(SpecimenFeatures.SAMPLES)
        policy.require(permission, Purpose.CARE)
        return specimens.lockAndFind(id)?.takeIf { policy.allows(permission, it.siteId) } ?: throw ResourceNotFound("sample")
    }

    private fun audit(
        action: String,
        specimen: Specimen,
        detail: Map<String, Any>,
    ) {
        auditLog.record(AuditEntry(action, "specimen.specimen", specimen.id.value, Purpose.CARE, detail = detail))
    }
}

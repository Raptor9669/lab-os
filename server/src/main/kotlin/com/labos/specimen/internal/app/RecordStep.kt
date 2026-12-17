package com.labos.specimen.internal.app

import com.labos.orders.OrderItems
import com.labos.orders.Visits
import com.labos.platform.ActorContext
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.Entitlements
import com.labos.platform.Ids
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import com.labos.platform.TenantContext
import com.labos.platform.TenantEvent
import com.labos.platform.nowMicros
import com.labos.specimen.SpecimenId
import com.labos.specimen.events.SpecimenAccepted
import com.labos.specimen.events.SpecimenCollected
import com.labos.specimen.events.SpecimenReceived
import com.labos.specimen.internal.SpecimenFeatures
import com.labos.specimen.internal.SpecimenPermissions
import com.labos.specimen.internal.db.SpecimenRepository
import com.labos.specimen.internal.domain.NotCollected
import com.labos.specimen.internal.domain.NotReceived
import com.labos.specimen.internal.domain.SampleRejected
import com.labos.specimen.internal.domain.Specimen
import com.labos.specimen.internal.domain.SpecimenStatus
import com.labos.specimen.internal.domain.SpecimenStep
import com.labos.specimen.internal.domain.Step
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/**
 * Records a sample's collection, receipt or acceptance (REQ-SPEC-003, ADR-041): in order, now, by
 * the staff member. A step already recorded leaves the sample as it is.
 */
@Service
internal class RecordStep(
    private val entitlements: Entitlements,
    private val policy: Policy,
    private val specimens: SpecimenRepository,
    private val orderItems: OrderItems,
    private val visits: Visits,
    private val auditLog: AuditLog,
    private val events: ApplicationEventPublisher,
    private val clock: Clock,
) {
    @Transactional
    fun record(
        id: SpecimenId,
        step: SpecimenStep,
    ): Specimen {
        val permission = step.permission()
        entitlements.require(SpecimenFeatures.SAMPLES)
        policy.require(permission, Purpose.CARE)
        // Held still, so two staff recording the same step record it once.
        val specimen = specimens.lockAndFind(id)?.takeIf { policy.allows(permission, it.siteId) } ?: throw ResourceNotFound("sample")
        // A rejected sample has passed collection and receipt, but is never accepted (ADR-063).
        if (specimen.status == SpecimenStatus.REJECTED && step == SpecimenStep.ACCEPTANCE) throw SampleRejected()
        if (specimen.status >= step.reaches) return specimen
        if (specimen.status != step.follows) throw step.outOfOrder()
        val now = clock.nowMicros()
        val recorded = specimen.after(step, Step(now, ActorContext.current().userId))
        specimens.update(recorded)
        if (step == SpecimenStep.ACCEPTANCE) orderItems.startProcessing(recorded.items)
        auditLog.record(
            AuditEntry(
                step.action,
                "specimen.specimen",
                recorded.id.value,
                Purpose.CARE,
                detail =
                    mapOf("sampleId" to recorded.sampleId.value),
            ),
        )
        events.publishEvent(step.event(recorded))
        return recorded
    }

    private fun SpecimenStep.permission(): String =
        when (this) {
            SpecimenStep.COLLECTION -> SpecimenPermissions.COLLECT
            SpecimenStep.RECEIPT -> SpecimenPermissions.RECEIVE
            SpecimenStep.ACCEPTANCE -> SpecimenPermissions.ACCEPT
        }

    /** Why [this] can't be recorded for a sample that hasn't reached the step it follows. */
    private fun SpecimenStep.outOfOrder(): RuntimeException =
        when (this) {
            SpecimenStep.COLLECTION -> IllegalStateException("A sample is collected from its label")
            SpecimenStep.RECEIPT -> NotCollected()
            SpecimenStep.ACCEPTANCE -> NotReceived()
        }

    private fun SpecimenStep.event(specimen: Specimen): TenantEvent {
        val eventId = Ids.new()
        val tenant = TenantContext.current()
        return when (this) {
            SpecimenStep.COLLECTION -> {
                SpecimenCollected(eventId, tenant, checkNotNull(specimen.collected).at, specimen.id, specimen.siteId, specimen.visitId)
            }

            SpecimenStep.RECEIPT -> {
                SpecimenReceived(eventId, tenant, checkNotNull(specimen.received).at, specimen.id, specimen.siteId, specimen.visitId)
            }

            SpecimenStep.ACCEPTANCE -> {
                val versions =
                    checkNotNull(visits.find(specimen.visitId)) { "A sample's visit stays" }.items.associate {
                        it.id to
                            it.testVersionId
                    }
                SpecimenAccepted(
                    eventId,
                    tenant,
                    checkNotNull(specimen.accepted).at,
                    specimen.id,
                    specimen.siteId,
                    specimen.visitId,
                    specimen.sampleId.value,
                    specimen.items.map { SpecimenAccepted.Item(it, checkNotNull(versions[it]) { "A sample's tests are its visit's" }) },
                )
            }
        }
    }
}

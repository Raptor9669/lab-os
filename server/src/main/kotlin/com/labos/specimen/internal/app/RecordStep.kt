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
import com.labos.specimen.SampleRemark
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
import com.labos.specimen.internal.domain.SpecimenStep
import com.labos.specimen.internal.domain.Step
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/**
 * Records a sample's collection, receipt or acceptance (REQ-SPEC-003, ADR-041): in order, now, by
 * the staff member. A step already recorded leaves the sample as it is. A poor sample may be
 * accepted with remarks, for its tests' validator and report (REQ-SPEC-022, ADR-145).
 */
@Service
internal class RecordStep(
    private val entitlements: Entitlements,
    private val policy: Policy,
    private val specimens: SpecimenRepository,
    private val orderItems: OrderItems,
    private val visits: Visits,
    private val stability: SampleStabilityChecks,
    private val auditLog: AuditLog,
    private val events: ApplicationEventPublisher,
    private val clock: Clock,
) {
    @Transactional
    fun record(
        id: SpecimenId,
        step: SpecimenStep,
        remarks: Set<SampleRemark> = emptySet(),
    ): Specimen {
        require(remarks.isEmpty() || step == SpecimenStep.ACCEPTANCE) { "Remarks are made as a sample is accepted" }
        val permission = step.permission()
        entitlements.require(SpecimenFeatures.SAMPLES)
        policy.require(permission, Purpose.CARE)
        // Held still, so two staff recording the same step record it once.
        val specimen = specimens.lockAndFind(id)?.takeIf { policy.allows(permission, it.siteId) } ?: throw ResourceNotFound("sample")
        // A rejected sample has passed collection and receipt, but is never accepted (ADR-063).
        if (specimen.rejection != null && step == SpecimenStep.ACCEPTANCE) throw SampleRejected()
        if (specimen.status >= step.reaches) return specimen
        if (specimen.status !in step.follows) throw step.outOfOrder()
        val now = clock.nowMicros()
        val recorded = specimen.after(step, Step(now, ActorContext.current().userId), remarks)
        specimens.update(recorded)
        if (step == SpecimenStep.ACCEPTANCE) orderItems.startProcessing(recorded.items)
        auditLog.record(
            AuditEntry(
                step.action,
                "specimen.specimen",
                recorded.id.value,
                Purpose.CARE,
                detail =
                    buildMap {
                        put("sampleId", recorded.sampleId.value)
                        if (step == SpecimenStep.ACCEPTANCE) recorded.remarks.forEach { put(it.code, true) }
                        if (step == SpecimenStep.RECEIPT) pastStability(recorded).takeIf { it > 0 }?.let { put("pastStability", it) }
                    },
            ),
        )
        events.publishEvent(step.event(recorded))
        return recorded
    }

    /** How many of its tests [received] came too late, or at the wrong temperature, for (REQ-SPEC-018). */
    private fun pastStability(received: Specimen): Int {
        val visit = checkNotNull(visits.find(received.visitId)) { "A sample's visit stays" }
        return stability.breaches(listOf(received), listOf(visit)).getValue(received).size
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
                val visit = checkNotNull(visits.find(specimen.visitId)) { "A sample's visit stays" }
                SpecimenAccepted(
                    eventId,
                    tenant,
                    checkNotNull(specimen.accepted).at,
                    specimen.id,
                    specimen.siteId,
                    specimen.visitId,
                    specimen.sampleId.value,
                    visit.workOf(specimen.items),
                )
            }
        }
    }
}

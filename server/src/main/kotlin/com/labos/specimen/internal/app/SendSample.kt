package com.labos.specimen.internal.app

import com.labos.catalog.SampleTemperature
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
import com.labos.specimen.SpecimenId
import com.labos.specimen.events.SpecimenSent
import com.labos.specimen.internal.SpecimenFeatures
import com.labos.specimen.internal.SpecimenPermissions
import com.labos.specimen.internal.db.SpecimenRepository
import com.labos.specimen.internal.domain.NotCollected
import com.labos.specimen.internal.domain.Sending
import com.labos.specimen.internal.domain.Specimen
import com.labos.specimen.internal.domain.SpecimenStatus
import com.labos.specimen.internal.domain.Step
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/**
 * Records that a collected sample leaves for the lab, now, and what it is kept at on the way
 * (REQ-SPEC-017, ADR-111). A sample already sent, or received, stays as it is.
 */
@Service
internal class SendSample(
    private val entitlements: Entitlements,
    private val policy: Policy,
    private val specimens: SpecimenRepository,
    private val auditLog: AuditLog,
    private val events: ApplicationEventPublisher,
    private val clock: Clock,
) {
    @Transactional
    fun send(
        id: SpecimenId,
        temperature: SampleTemperature,
    ): Specimen {
        entitlements.require(SpecimenFeatures.SAMPLES)
        policy.require(SpecimenPermissions.SEND, Purpose.CARE)
        // Held still, so a sample scanned twice is sent once.
        val specimen =
            specimens.lockAndFind(id)?.takeIf { policy.allows(SpecimenPermissions.SEND, it.siteId) } ?: throw ResourceNotFound("sample")
        if (specimen.status == SpecimenStatus.LABELLED) throw NotCollected()
        if (specimen.status != SpecimenStatus.COLLECTED) return specimen
        val sent = Step(clock.nowMicros(), ActorContext.current().userId)
        val sending = specimen.copy(status = SpecimenStatus.IN_TRANSIT, sending = Sending(sent, temperature))
        specimens.update(sending)
        auditLog.record(
            AuditEntry(
                "specimen.sample.sent",
                "specimen.specimen",
                sending.id.value,
                Purpose.CARE,
                detail = mapOf("sampleId" to sending.sampleId.value, "temperature" to temperature.code),
            ),
        )
        events.publishEvent(SpecimenSent(Ids.new(), TenantContext.current(), sent.at, sending.id, sending.siteId, sending.visitId))
        return sending
    }
}

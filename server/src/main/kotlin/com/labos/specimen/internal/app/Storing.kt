package com.labos.specimen.internal.app

import com.labos.platform.ActorContext
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.Entitlements
import com.labos.platform.FieldError
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import com.labos.platform.nowMicros
import com.labos.specimen.SpecimenId
import com.labos.specimen.internal.SpecimenFeatures
import com.labos.specimen.internal.SpecimenPermissions
import com.labos.specimen.internal.db.RackRepository
import com.labos.specimen.internal.db.SpecimenRepository
import com.labos.specimen.internal.db.StorageRepository
import com.labos.specimen.internal.domain.InvalidStorage
import com.labos.specimen.internal.domain.NotAccepted
import com.labos.specimen.internal.domain.Position
import com.labos.specimen.internal.domain.PositionTaken
import com.labos.specimen.internal.domain.Rack
import com.labos.specimen.internal.domain.RackElsewhere
import com.labos.specimen.internal.domain.RackFull
import com.labos.specimen.internal.domain.RackId
import com.labos.specimen.internal.domain.SampleDisposed
import com.labos.specimen.internal.domain.SampleRejected
import com.labos.specimen.internal.domain.Specimen
import com.labos.specimen.internal.domain.SpecimenStatus
import com.labos.specimen.internal.domain.Step
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/**
 * Stores accepted samples in their site's racks (REQ-SPEC-010, ADR-064): at the position named, or
 * the rack's first free one, row by row. Storing a stored sample moves it.
 */
@Service
internal class Storing(
    private val entitlements: Entitlements,
    private val policy: Policy,
    private val specimens: SpecimenRepository,
    private val racks: RackRepository,
    private val storage: StorageRepository,
    private val auditLog: AuditLog,
    private val clock: Clock,
) {
    @Transactional
    fun store(
        id: SpecimenId,
        rackId: RackId,
        position: String?,
    ): Specimen {
        entitlements.require(SpecimenFeatures.SAMPLES)
        policy.require(SpecimenPermissions.STORE, Purpose.CARE)
        val specimen =
            specimens.lockAndFind(id)?.takeIf { policy.allows(SpecimenPermissions.STORE, it.siteId) } ?: throw ResourceNotFound("sample")
        // Held still, so two samples stored at once never take one free position.
        val rack = racks.find(rackId, lock = true)?.takeIf { it.inUse } ?: throw InvalidStorage(listOf(FieldError("rackId", "Unknown")))
        val asked = position?.let { parsed(it, rack) }
        storable(specimen)
        if (rack.siteId != specimen.siteId) throw RackElsewhere()
        val current = specimen.storage?.takeIf { it.rack.id == rack.id }?.position
        if (asked != null && asked == current) return specimen
        val chosen = free(rack, asked)
        storage.store(specimen.id, rack.id, chosen, Step(clock.nowMicros(), ActorContext.current().userId))
        if (specimen.status != SpecimenStatus.STORED) specimens.update(specimen.copy(status = SpecimenStatus.STORED))
        auditLog.record(
            AuditEntry(
                if (specimen.storage == null) "specimen.sample.stored" else "specimen.sample.moved",
                "specimen.specimen",
                specimen.id.value,
                Purpose.CARE,
                detail = mapOf("sampleId" to specimen.sampleId.value, "rack" to rack.id.value, "position" to chosen.code),
            ),
        )
        return checkNotNull(specimens.find(specimen.id))
    }

    /** [asked] if it is free, else the rack's first free position, row by row, when none was asked for. */
    private fun free(
        rack: Rack,
        asked: Position?,
    ): Position {
        val taken = storage.taken(rack.id)
        return when {
            asked == null -> rack.positions().firstOrNull { it !in taken } ?: throw RackFull()
            asked in taken -> throw PositionTaken()
            else -> asked
        }
    }

    private fun parsed(
        code: String,
        rack: Rack,
    ): Position {
        val parsed = Position.parse(code) ?: throw InvalidStorage(listOf(FieldError("position", "Format")))
        if (!rack.holds(parsed)) throw InvalidStorage(listOf(FieldError("position", "OutOfRack")))
        return parsed
    }

    /** Refuses [specimen] unless it is accepted, or stored and so moved. */
    private fun storable(specimen: Specimen) {
        when (specimen.status) {
            SpecimenStatus.ACCEPTED, SpecimenStatus.STORED -> Unit
            SpecimenStatus.REJECTED -> throw SampleRejected()
            SpecimenStatus.DISPOSED -> throw SampleDisposed()
            SpecimenStatus.LABELLED, SpecimenStatus.COLLECTED, SpecimenStatus.IN_TRANSIT, SpecimenStatus.RECEIVED -> throw NotAccepted()
        }
    }
}

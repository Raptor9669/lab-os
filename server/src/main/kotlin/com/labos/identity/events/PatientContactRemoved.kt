package com.labos.identity.events

import com.labos.identity.PatientId
import com.labos.platform.TenantEvent
import com.labos.platform.TenantId
import com.labos.platform.UserId
import java.time.Instant
import java.util.UUID

/**
 * A mobile number or email address was taken off a patient's record (ADR-140), so what the lab sent
 * there must stop opening. It carries the ID only, never the number (guide §5.4): a module that
 * keeps where it sent something compares that with the record as it now is.
 */
data class PatientContactRemoved(
    override val eventId: UUID,
    override val tenantId: TenantId,
    override val occurredAt: Instant,
    val patientId: PatientId,
    /** The member of staff who took it off. */
    val removedBy: UserId,
) : TenantEvent

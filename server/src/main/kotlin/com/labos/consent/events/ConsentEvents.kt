package com.labos.consent.events

import com.labos.identity.PatientId
import com.labos.platform.TenantEvent
import com.labos.platform.TenantId
import java.time.Instant
import java.util.UUID

/** A patient consented to [purposes] in capture [captureId]. IDs and purpose codes only (guide §5.4). */
data class ConsentGiven(
    override val eventId: UUID,
    override val tenantId: TenantId,
    override val occurredAt: Instant,
    val patientId: PatientId,
    val captureId: UUID,
    val purposes: List<String>,
) : TenantEvent

/**
 * A patient no longer consents to [purposes]: they withdrew, or left them unticked when asked
 * again in capture [captureId]. Whatever relies on those purposes stops (guide §22.8).
 */
data class ConsentWithdrawn(
    override val eventId: UUID,
    override val tenantId: TenantId,
    override val occurredAt: Instant,
    val patientId: PatientId,
    val captureId: UUID?,
    val purposes: List<String>,
) : TenantEvent

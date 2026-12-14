package com.labos.consent.events

import com.labos.identity.PatientId
import com.labos.platform.TenantEvent
import com.labos.platform.TenantId
import java.time.Instant
import java.util.UUID

/** A patient asked the lab to act on one of their rights; [type] is its code, such as `erasure` (ADR-033). */
data class RightsRequestOpened(
    override val eventId: UUID,
    override val tenantId: TenantId,
    override val occurredAt: Instant,
    val requestId: UUID,
    val patientId: PatientId,
    val type: String,
    val dueAt: Instant,
) : TenantEvent

/** An open request came near its deadline (`due_soon`) or passed it (`overdue`). */
data class RightsRequestEscalated(
    override val eventId: UUID,
    override val tenantId: TenantId,
    override val occurredAt: Instant,
    val requestId: UUID,
    val patientId: PatientId,
    val type: String,
    val stage: String,
) : TenantEvent

/** The lab answered a request, with [outcome]: `completed`, `partly-completed` or `refused`. */
data class RightsRequestClosed(
    override val eventId: UUID,
    override val tenantId: TenantId,
    override val occurredAt: Instant,
    val requestId: UUID,
    val patientId: PatientId,
    val type: String,
    val outcome: String,
) : TenantEvent

package com.labos.orders.events

import com.labos.orders.VisitId
import com.labos.platform.TenantEvent
import com.labos.platform.TenantId
import java.time.Instant
import java.util.UUID

/**
 * A visit's copy of its patient's name, sex or birth date was brought up to date with a correction
 * of the patient's record (ADR-103), or what it records of a pregnancy was corrected (ADR-110). It
 * carries IDs only: a listener reads the visit again.
 */
data class VisitPatientCorrected(
    override val eventId: UUID,
    override val tenantId: TenantId,
    override val occurredAt: Instant,
    val visitId: VisitId,
    /** Whether the sex, the birth date or the pregnancy changed, which reference ranges go by. */
    val clinical: Boolean,
) : TenantEvent

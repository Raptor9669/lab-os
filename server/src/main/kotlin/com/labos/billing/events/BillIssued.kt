package com.labos.billing.events

import com.labos.billing.BillId
import com.labos.identity.PatientId
import com.labos.orders.VisitId
import com.labos.platform.Paise
import com.labos.platform.SiteId
import com.labos.platform.TenantEvent
import com.labos.platform.TenantId
import java.time.Instant
import java.util.UUID

/** A visit's Bill of Supply was issued (ADR-040). It carries IDs and the total only. */
data class BillIssued(
    override val eventId: UUID,
    override val tenantId: TenantId,
    override val occurredAt: Instant,
    val billId: BillId,
    val siteId: SiteId,
    val visitId: VisitId,
    val patientId: PatientId,
    val total: Paise,
) : TenantEvent

package com.labos.results.events

import com.labos.orders.OrderItemId
import com.labos.orders.VisitId
import com.labos.platform.TenantEvent
import com.labos.platform.TenantId
import com.labos.results.TestResultId
import com.labos.specimen.SpecimenId
import java.time.Instant
import java.util.UUID

/** A technologist validated a test's result technically (plan §3.5, ADR-044): it awaits a signatory. */
data class ResultValidated(
    override val eventId: UUID,
    override val tenantId: TenantId,
    override val occurredAt: Instant,
    val testResultId: TestResultId,
    val orderItemId: OrderItemId,
    val specimenId: SpecimenId,
    val visitId: VisitId,
) : TenantEvent

package com.labos.instruments.events

import com.labos.catalog.TestVersionId
import com.labos.instruments.AnalyzerId
import com.labos.instruments.InstrumentResultId
import com.labos.orders.OrderItemId
import com.labos.platform.TenantEvent
import com.labos.platform.TenantId
import com.labos.specimen.SpecimenId
import java.time.Instant
import java.util.UUID

/**
 * A live analyzer sent a result for a parameter of a test the sample was accepted for (ADR-043).
 * IDs only: the result is read with [com.labos.instruments.InstrumentResults].
 */
data class InstrumentResultReceived(
    override val eventId: UUID,
    override val tenantId: TenantId,
    override val occurredAt: Instant,
    val resultId: InstrumentResultId,
    val analyzerId: AnalyzerId,
    val specimenId: SpecimenId,
    val orderItemId: OrderItemId,
    val testVersionId: TestVersionId,
    val parameterCode: String,
) : TenantEvent

package com.labos.instruments.events

import com.labos.instruments.AnalyzerId
import com.labos.platform.TenantEvent
import com.labos.platform.TenantId
import java.time.Instant
import java.util.UUID

/**
 * A live analyzer sent a message with quality-control values (ADR-123). IDs only: the values are
 * read with [com.labos.instruments.QcMeasurements].
 */
data class QcResultReceived(
    override val eventId: UUID,
    override val tenantId: TenantId,
    override val occurredAt: Instant,
    /** The instrument message the values came in. */
    val messageId: UUID,
    val analyzerId: AnalyzerId,
) : TenantEvent

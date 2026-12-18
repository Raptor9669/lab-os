package com.labos.quality.events

import com.labos.catalog.TestId
import com.labos.instruments.AnalyzerId
import com.labos.platform.TenantEvent
import com.labos.platform.TenantId
import java.time.Instant
import java.util.UUID

/** A QC run of [testId] on [analyzerId] failed a rejection rule: its results are held until the violation is resolved (ADR-083). */
data class QcViolationRaised(
    override val eventId: UUID,
    override val tenantId: TenantId,
    override val occurredAt: Instant,
    val violationId: UUID,
    val analyzerId: AnalyzerId,
    val testId: TestId,
) : TenantEvent

/** The corrective action of a QC violation was recorded: [testId] on [analyzerId] is no longer held by it. */
data class QcViolationResolved(
    override val eventId: UUID,
    override val tenantId: TenantId,
    override val occurredAt: Instant,
    val violationId: UUID,
    val analyzerId: AnalyzerId,
    val testId: TestId,
) : TenantEvent

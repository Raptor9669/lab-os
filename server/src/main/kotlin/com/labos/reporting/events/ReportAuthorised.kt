package com.labos.reporting.events

import com.labos.orders.VisitId
import com.labos.platform.TenantEvent
import com.labos.platform.TenantId
import com.labos.reporting.ReportId
import com.labos.reporting.ReportVersionId
import java.time.Instant
import java.util.UUID

/** A signatory signed a version of a visit's report (plan §3.5, ADR-048): it may now be released and delivered. */
data class ReportAuthorised(
    override val eventId: UUID,
    override val tenantId: TenantId,
    override val occurredAt: Instant,
    val reportId: ReportId,
    val versionId: ReportVersionId,
    val visitId: VisitId,
) : TenantEvent

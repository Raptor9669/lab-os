package com.labos.connect.events

import com.labos.connect.PrintJobId
import com.labos.platform.TenantEvent
import com.labos.platform.TenantId
import java.time.Instant
import java.util.UUID

/**
 * A printer's device says a print job came out (guide §11.7): the module that queued it can now
 * count the label or the report as printed. A job that fails or expires announces nothing.
 */
data class PrintJobPrinted(
    override val eventId: UUID,
    override val tenantId: TenantId,
    override val occurredAt: Instant,
    val printJobId: PrintJobId,
) : TenantEvent

package com.labos.platform

import java.time.Instant
import java.util.UUID

/**
 * A lab admin deactivated a staff member's account (implementation guide §22.3). From now on the
 * account holds no permission in the lab, so a module that assigns work to staff can hand theirs on.
 */
data class UserDeactivated(
    override val eventId: UUID,
    override val tenantId: TenantId,
    override val occurredAt: Instant,
    val userId: UserId,
) : TenantEvent

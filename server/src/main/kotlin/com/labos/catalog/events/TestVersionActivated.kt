package com.labos.catalog.events

import com.labos.catalog.TestId
import com.labos.catalog.TestVersionId
import com.labos.platform.TenantEvent
import com.labos.platform.TenantId
import java.time.Instant
import java.util.UUID

/**
 * The pathologist approved a version of a lab's test, which is its active version from
 * [occurredAt] (ADR-037). It carries the IDs and the test's code only.
 */
data class TestVersionActivated(
    override val eventId: UUID,
    override val tenantId: TenantId,
    override val occurredAt: Instant,
    val testId: TestId,
    val versionId: TestVersionId,
    val code: String,
    val number: Int,
) : TenantEvent

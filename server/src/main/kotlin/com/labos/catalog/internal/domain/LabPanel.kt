package com.labos.catalog.internal.domain

import java.time.Instant
import java.util.UUID

/**
 * A panel of the lab's tests, reported together under its [name], by the lab's own code, which never
 * changes (ADR-113). Its [version] is the optimistic lock: every change moves it on.
 */
internal data class LabPanel(
    val id: UUID,
    val code: String,
    val name: String,
    /** The lab's tests, in the order the panel lists them. */
    val tests: List<UUID>,
    val status: TestSetStatus,
    val version: Int,
    val createdAt: Instant,
    val updatedAt: Instant,
)

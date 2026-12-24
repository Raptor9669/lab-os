package com.labos.catalog.internal.domain

import java.time.Instant
import java.util.UUID

/**
 * A package of the lab's tests, by the lab's own code, which never changes (ADR-052). Its [version]
 * is the optimistic lock: every change moves it on.
 */
internal data class LabPackage(
    val id: UUID,
    val code: String,
    val name: String,
    /** The lab's tests, in the order the package lists them. */
    val tests: List<UUID>,
    val status: TestSetStatus,
    val version: Int,
    val createdAt: Instant,
    val updatedAt: Instant,
)

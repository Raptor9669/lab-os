package com.labos.reporting

import java.util.UUID

/** A signed version of a report (ADR-048): its PDF, as signed, never changes. */
@JvmInline
value class ReportVersionId(
    val value: UUID,
) {
    override fun toString(): String = value.toString()
}

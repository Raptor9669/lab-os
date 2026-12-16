package com.labos.reporting

import java.util.UUID

/** A visit's report (ADR-046). */
@JvmInline
value class ReportId(
    val value: UUID,
) {
    override fun toString(): String = value.toString()
}

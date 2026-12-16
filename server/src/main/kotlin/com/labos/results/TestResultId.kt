package com.labos.results

import java.util.UUID

/** The result of one test an accepted sample carries (ADR-044). */
@JvmInline
value class TestResultId(
    val value: UUID,
) {
    override fun toString(): String = value.toString()
}

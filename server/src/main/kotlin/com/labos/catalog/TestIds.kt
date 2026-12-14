package com.labos.catalog

import java.util.UUID

/** A test the lab offers (ADR-037). Never shared across labs. */
@JvmInline
value class TestId(
    val value: UUID,
) {
    override fun toString(): String = value.toString()
}

/** One version of a lab's test. Orders and results point at a version, so a later one never changes what they showed. */
@JvmInline
value class TestVersionId(
    val value: UUID,
) {
    override fun toString(): String = value.toString()
}

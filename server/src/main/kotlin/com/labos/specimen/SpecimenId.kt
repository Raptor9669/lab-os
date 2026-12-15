package com.labos.specimen

import java.util.UUID

/** A sample: one tube, from its label on (ADR-041). Never shared across labs. */
@JvmInline
value class SpecimenId(
    val value: UUID,
) {
    override fun toString(): String = value.toString()
}

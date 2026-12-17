package com.labos.identity

import com.labos.platform.Ids
import java.util.UUID

/** A practitioner in one lab's index (ADR-018, ADR-057). */
@JvmInline
value class PractitionerId(
    val value: UUID,
) {
    override fun toString(): String = value.toString()

    companion object {
        fun new(): PractitionerId = PractitionerId(Ids.new())
    }
}

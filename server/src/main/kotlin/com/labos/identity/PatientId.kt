package com.labos.identity

import com.labos.platform.Ids
import java.util.UUID

/** A patient in one lab's index. Never shared across labs. */
@JvmInline
value class PatientId(
    val value: UUID,
) {
    override fun toString(): String = value.toString()

    companion object {
        fun new(): PatientId = PatientId(Ids.new())
    }
}

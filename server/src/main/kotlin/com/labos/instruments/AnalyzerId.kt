package com.labos.instruments

import java.util.UUID

/** An analyzer of the lab (ADR-043). */
@JvmInline
value class AnalyzerId(
    val value: UUID,
) {
    override fun toString(): String = value.toString()
}

/** One result an analyzer sent, in one of its messages. */
@JvmInline
value class InstrumentResultId(
    val value: UUID,
) {
    override fun toString(): String = value.toString()
}

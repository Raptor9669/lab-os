package com.labos.connect

import java.util.UUID

/** A printer one of the lab's devices reaches (ADR-042). */
@JvmInline
value class PrinterId(
    val value: UUID,
) {
    override fun toString(): String = value.toString()
}

/** A print job: printer commands on their way to a printer, through its device (ADR-042). */
@JvmInline
value class PrintJobId(
    val value: UUID,
) {
    override fun toString(): String = value.toString()
}

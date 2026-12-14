package com.labos.orders

import java.util.UUID

/** A patient's visit to one of the lab's sites. Never shared across labs. */
@JvmInline
value class VisitId(
    val value: UUID,
) {
    override fun toString(): String = value.toString()
}

/** One test ordered at a visit. Samples, results and bill lines point at it. */
@JvmInline
value class OrderItemId(
    val value: UUID,
) {
    override fun toString(): String = value.toString()
}

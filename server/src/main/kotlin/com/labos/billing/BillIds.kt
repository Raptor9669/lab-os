package com.labos.billing

import java.util.UUID

/** A Bill of Supply. Never shared across labs. */
@JvmInline
value class BillId(
    val value: UUID,
) {
    override fun toString(): String = value.toString()
}

/** A payment against a bill. */
@JvmInline
value class PaymentId(
    val value: UUID,
) {
    override fun toString(): String = value.toString()
}

/** A discount asked for on a visit (ADR-053). */
@JvmInline
value class DiscountId(
    val value: UUID,
) {
    override fun toString(): String = value.toString()
}

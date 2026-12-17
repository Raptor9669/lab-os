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

/** Money a patient paid before a bill, acknowledged with a receipt voucher (ADR-054). */
@JvmInline
value class AdvanceId(
    val value: UUID,
) {
    override fun toString(): String = value.toString()
}

/** Money given back for a bill or an advance, which may cancel its bill (ADR-055). */
@JvmInline
value class RefundId(
    val value: UUID,
) {
    override fun toString(): String = value.toString()
}

/** One staff member's close of their day at a site (ADR-056). */
@JvmInline
value class DayCloseId(
    val value: UUID,
) {
    override fun toString(): String = value.toString()
}

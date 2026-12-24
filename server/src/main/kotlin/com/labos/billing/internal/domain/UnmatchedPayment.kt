package com.labos.billing.internal.domain

import com.labos.billing.BillId
import com.labos.platform.FieldError
import com.labos.platform.Paise
import com.labos.platform.SiteId
import com.labos.platform.UserId
import java.time.Instant
import java.util.UUID

/** Why money the gateway took for a bill's UPI QR couldn't be applied to the bill (ADR-062). */
internal enum class UnmatchedReason(
    val code: String,
) {
    BILL_CANCELLED("bill-cancelled"),

    /** The bill's cancellation waits for approval, so it takes no payment. */
    CANCELLATION_WAITING("cancellation-waiting"),
    MORE_THAN_DUE("more-than-due"),

    /** A cheque for the bill waited for the bank (ADR-136). */
    CHEQUE_WAITING("cheque-waiting"),

    /** The desk recorded a payment by hand with the same UPI reference. */
    REFERENCE_USED("reference-used"),
    ;

    companion object {
        fun fromCode(code: String): UnmatchedReason = entries.first { it.code == code }
    }
}

/**
 * Money the gateway took for a bill's UPI QR that couldn't be applied to the bill (ADR-062). The lab
 * gives it back at its gateway, then records the gateway's refund here.
 */
internal data class UnmatchedPayment(
    /** The QR's own: a QR is paid once. */
    val id: UUID,
    val billId: BillId,
    val siteId: SiteId,
    val amount: Paise,
    /** The gateway's UPI reference (UTR), to find the payment by at the gateway. */
    val upiReference: String,
    val paidAt: Instant,
    val reason: UnmatchedReason,
    val foundAt: Instant,
    /** How it was given back; null while it waits to be. */
    val refund: GatewayRefund? = null,
    val version: Int = 1,
) {
    /** It given back as [refund] says, at its next version. */
    fun refunded(refund: GatewayRefund): UnmatchedPayment = copy(refund = refund, version = version + 1)

    override fun toString(): String = "UnmatchedPayment($id, $reason)"
}

/** A refund the lab made at its gateway, as someone recorded it here. */
internal data class GatewayRefund(
    /** The gateway's own reference for the refund. */
    val reference: String,
    val recordedAt: Instant,
    val recordedBy: UserId,
) {
    companion object {
        const val MAX_REFERENCE = 100

        /** Why [reference], trimmed, can't be one, or null when it can. */
        fun problem(reference: String): FieldError? =
            when {
                reference.isEmpty() -> FieldError(REFERENCE, "Required")
                reference.length > MAX_REFERENCE -> FieldError(REFERENCE, "Size")
                else -> null
            }

        /** The request's field. */
        const val REFERENCE = "refundReference"
    }
}

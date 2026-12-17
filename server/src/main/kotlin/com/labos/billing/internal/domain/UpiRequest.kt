package com.labos.billing.internal.domain

import com.labos.billing.BillId
import com.labos.billing.PaymentId
import com.labos.integration.Payee
import com.labos.integration.PaymentRequestId
import com.labos.platform.Paise
import com.labos.platform.SiteId
import com.labos.platform.UserId
import java.time.Instant
import java.util.UUID

/** Where a bill's UPI QR stands, as stored (ADR-062). */
internal enum class UpiRequestStatus(
    val code: String,
) {
    WAITING("waiting"),
    PAID("paid"),
    CANCELLED("cancelled"),

    /** The gateway took the money, but it could no longer be applied to the bill: it is refunded through the gateway. */
    UNMATCHED("unmatched"),
    ;

    companion object {
        fun fromCode(code: String): UpiRequestStatus = entries.first { it.code == code }
    }
}

/** Where a bill's UPI QR stands, as the desk sees it: a waiting QR past its time has expired. */
internal enum class UpiRequestState(
    val code: String,
) {
    WAITING("waiting"),
    EXPIRED("expired"),
    PAID("paid"),
    CANCELLED("cancelled"),
    UNMATCHED("unmatched"),
}

/** A UPI QR for the exact amount, shown at the desk for a bill and paid through the lab's gateway (ADR-062). */
internal data class UpiRequest(
    val id: UUID,
    val billId: BillId,
    val siteId: SiteId,
    val paymentRequestId: PaymentRequestId,
    val amount: Paise,
    /** The `upi://pay` link the QR carries. */
    val upiUri: String,
    val payee: Payee,
    val requestedAt: Instant,
    val requestedBy: UserId,
    val expiresAt: Instant,
    val status: UpiRequestStatus,
    val paymentId: PaymentId? = null,
) {
    /** The caller's reference integration keeps for it, which its confirmation names. */
    val reference: String get() = referenceOf(id)

    fun stateAt(now: Instant): UpiRequestState =
        when (status) {
            UpiRequestStatus.WAITING -> if (now.isBefore(expiresAt)) UpiRequestState.WAITING else UpiRequestState.EXPIRED
            UpiRequestStatus.PAID -> UpiRequestState.PAID
            UpiRequestStatus.CANCELLED -> UpiRequestState.CANCELLED
            UpiRequestStatus.UNMATCHED -> UpiRequestState.UNMATCHED
        }

    companion object {
        private const val REFERENCE_PREFIX = "billing.upi_request/"

        fun referenceOf(id: UUID): String = REFERENCE_PREFIX + id

        /** The QR a confirmation's reference names, or null when it names something else. */
        fun idOf(reference: String): UUID? =
            reference.takeIf {
                it.startsWith(REFERENCE_PREFIX)
            }?.let { runCatching { UUID.fromString(it.removePrefix(REFERENCE_PREFIX)) }.getOrNull() }
    }
}

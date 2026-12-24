package com.labos.billing.internal.app

import com.labos.billing.internal.BillingFeatures
import com.labos.billing.internal.BillingPermissions
import com.labos.billing.internal.db.BillRepository
import com.labos.billing.internal.db.UnmatchedPaymentRepository
import com.labos.billing.internal.db.Voucher
import com.labos.billing.internal.domain.GatewayRefund
import com.labos.billing.internal.domain.InvalidRefund
import com.labos.billing.internal.domain.UnmatchedPayment
import com.labos.billing.internal.domain.UnmatchedPaymentRefunded
import com.labos.platform.ActorContext
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.Entitlements
import com.labos.platform.FieldError
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import com.labos.platform.SiteDetails
import com.labos.platform.Sites
import com.labos.platform.StaleVersion
import com.labos.platform.nowMicros
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.util.UUID

/** An unmatched payment with what its screen shows besides. */
internal data class UnmatchedPaymentDetails(
    val payment: UnmatchedPayment,
    val site: SiteDetails,
    /** Its bill's number, with the patient as the bill recorded them. */
    val bill: Voucher,
)

/**
 * Money the gateway took that couldn't be applied to its bill (REQ-BILL-016, ADR-062), for whoever
 * approves refunds at the bill's site: they give it back at the lab's gateway, then record the
 * gateway's refund here. It was never on the bill, so it is no [Refunds] refund and has no receipt.
 */
@Service
internal class UnmatchedPayments(
    private val entitlements: Entitlements,
    private val policy: Policy,
    private val unmatched: UnmatchedPaymentRepository,
    private val bills: BillRepository,
    private val sites: Sites,
    private val auditLog: AuditLog,
    private val clock: Clock,
) {
    /** Those still to be given back, at the sites the staff member approves refunds at, oldest first. */
    @Transactional(readOnly = true)
    fun waiting(): List<UnmatchedPaymentDetails> {
        allowed()
        return details(unmatched.waiting().filter(::isTheirs))
    }

    /** Records that unmatched payment [id], at [version], was given back at the gateway, by the gateway's own [reference]. */
    @Transactional
    fun refunded(
        id: UUID,
        version: Int,
        reference: String,
    ): UnmatchedPaymentDetails {
        allowed()
        val trimmed = validReference(reference)
        val payment = unmatched.find(id)?.takeIf(::isTheirs) ?: throw ResourceNotFound("billing.unmatched-payment")
        if (payment.version != version) throw StaleVersion()
        if (payment.refund != null) throw UnmatchedPaymentRefunded()
        // The gateway refunds a payment once, so the same reference again is a slip.
        if (unmatched.isRefundRecorded(trimmed)) throw InvalidRefund(listOf(FieldError(GatewayRefund.REFERENCE, "Used")))
        val me = checkNotNull(ActorContext.current().userId) { "Only staff record refunds" }
        val refunded = payment.refunded(GatewayRefund(trimmed, clock.nowMicros(), me))
        unmatched.refund(refunded)
        auditLog.record(
            AuditEntry(
                "billing.unmatched-payment.refunded",
                "billing.unmatched-payment",
                refunded.id,
                Purpose.BILLING,
                detail =
                    mapOf(
                        "bill" to refunded.billId.value,
                        "site" to refunded.siteId.value,
                        "amountPaise" to refunded.amount.value,
                        "refundReference" to trimmed,
                    ),
            ),
        )
        return details(listOf(refunded)).single()
    }

    private fun validReference(entered: String): String {
        val trimmed = entered.trim()
        GatewayRefund.problem(trimmed)?.let { throw InvalidRefund(listOf(it)) }
        return trimmed
    }

    private fun details(payments: List<UnmatchedPayment>): List<UnmatchedPaymentDetails> {
        val vouchers = bills.vouchers(payments.map { it.billId }.toSet())
        val siteDetails = payments.map { it.siteId }.distinct().associateWith { checkNotNull(sites.find(it)) { "No site $it" } }
        return payments.map { UnmatchedPaymentDetails(it, siteDetails.getValue(it.siteId), vouchers.getValue(it.billId)) }
    }

    private fun isTheirs(payment: UnmatchedPayment): Boolean = policy.allows(BillingPermissions.APPROVE_REFUNDS, payment.siteId)

    private fun allowed() {
        entitlements.require(BillingFeatures.BILLS)
        policy.require(BillingPermissions.APPROVE_REFUNDS, Purpose.BILLING)
    }
}

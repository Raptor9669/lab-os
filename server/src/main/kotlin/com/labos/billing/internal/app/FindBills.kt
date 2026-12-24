package com.labos.billing.internal.app

import com.labos.billing.AdvanceId
import com.labos.billing.BillId
import com.labos.billing.internal.BillingFeatures
import com.labos.billing.internal.BillingPermissions
import com.labos.billing.internal.db.AdvanceRepository
import com.labos.billing.internal.db.BillMessageRepository
import com.labos.billing.internal.db.BillRepository
import com.labos.billing.internal.db.PayerReceiptRepository
import com.labos.billing.internal.db.PaymentRepository
import com.labos.billing.internal.db.RefundRepository
import com.labos.billing.internal.db.UpiRequestRepository
import com.labos.billing.internal.domain.Bill
import com.labos.billing.internal.domain.BillMessage
import com.labos.billing.internal.domain.BillSupplier
import com.labos.billing.internal.domain.Payment
import com.labos.billing.internal.domain.UpiRequest
import com.labos.integration.Payments
import com.labos.orders.VisitId
import com.labos.platform.Entitlements
import com.labos.platform.Labs
import com.labos.platform.Paise
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import com.labos.platform.SiteDetails
import com.labos.platform.SiteId
import com.labos.platform.Sites
import com.labos.platform.StaffNames
import com.labos.platform.UserId
import com.labos.platform.nowMicros
import com.labos.platform.total
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.util.UUID

/** A bill with what its screen shows besides: its payments, the lab, the site, and who acted. */
internal data class BillDetails(
    val bill: Bill,
    val payments: List<Payment>,
    /** What the bill says of the lab; only its name on one issued before bills copied it (ADR-135). */
    val supplier: BillSupplier,
    val site: SiteDetails,
    val staffNames: Map<UserId, String>,
    /** The receipt number of each advance the bill's payments came from (ADR-054). */
    val advanceNumbers: Map<AdvanceId, String> = emptyMap(),
    /** The reference of each payer's receipt the bill's payments are part of (ADR-136). */
    val receiptReferences: Map<UUID, String> = emptyMap(),
    /** Whether a cheque for it waits for the bank, so it takes nothing else (ADR-136). */
    val chequeWaiting: Boolean = false,
    /** What its issued refunds gave back (ADR-055). */
    val refunded: Paise = Paise.ZERO,
    /** What its issued credits took off what is due (ADR-139). */
    val credited: Paise = Paise.ZERO,
    /** Whether a refund cancelled it. */
    val cancelled: Boolean = false,
    /** Whether it was cancelled to be billed again (ADR-139). */
    val toBillAgain: Boolean = false,
    /** Its UPI QR waiting to be paid, if any (ADR-062). */
    val upiWaiting: UpiRequest? = null,
    /** Whether the lab has a payment gateway connected, so a UPI QR can be made (ADR-062). */
    val upiQrAvailable: Boolean = false,
    /** The last message that told the patient what it came to (ADR-159). */
    val message: BillMessage? = null,
) {
    /** What was paid; a payment reversed pays nothing (ADR-139). */
    val paid: Paise get() = payments.filter { it.reversedAt == null }.map { it.amount }.total()

    /** What is left to pay: refunds lower the charge as much as what was paid, and a cancelled bill owes nothing. */
    val due: Paise get() = if (cancelled) Paise.ZERO else bill.total - credited - paid
}

/** The current lab's bills, at the sites the staff member works at: a bill elsewhere is no bill to them. */
@Service
internal class FindBills(
    private val entitlements: Entitlements,
    private val policy: Policy,
    private val bills: BillRepository,
    private val paymentRecords: PaymentRepository,
    private val sites: Sites,
    private val labs: Labs,
    private val names: StaffNames,
    private val advances: AdvanceRepository,
    private val refunds: RefundRepository,
    private val upis: UpiRequestRepository,
    private val receipts: PayerReceiptRepository,
    private val gateway: Payments,
    private val messages: BillMessageRepository,
    private val clock: Clock,
) {
    @Transactional(readOnly = true)
    fun get(id: BillId): BillDetails {
        allowed()
        val bill = bills.find(id)?.takeIf(::visible) ?: throw ResourceNotFound("bill")
        return details(listOf(bill)).single()
    }

    /** [visit]'s bills: its first, then any for tests added since (ADR-112). */
    @Transactional(readOnly = true)
    fun ofVisit(visit: VisitId): List<BillDetails> {
        allowed()
        return details(bills.ofVisit(visit).filter(::visible))
    }

    /** [bills] as their screen shows them; also for a bill just issued or paid. */
    @Transactional(readOnly = true)
    fun details(bills: List<Bill>): List<BillDetails> {
        if (bills.isEmpty()) return emptyList()
        val payments = paymentRecords.ofBills(bills.map { it.id })
        val siteDetails: Map<SiteId, SiteDetails> =
            bills.map { it.siteId }.distinct().associateWith { checkNotNull(sites.find(it)) { "No site $it" } }
        val staff = (bills.mapNotNull { it.issuedBy } + payments.values.flatten().mapNotNull { it.receivedBy }).toSet()
        val staffNames = names.of(staff)
        val legalName = if (bills.any { it.supplier == null }) labs.current().legalName else ""
        val advanceNumbers = advances.numbers(payments.values.flatten().mapNotNull { it.advanceId }.toSet())
        val receiptReferences = receipts.references(payments.values.flatten().mapNotNull { it.payerReceiptId }.toSet())
        val ids = bills.map { it.id }
        val chequeWaiting = receipts.waitingFor(ids)
        val refunded = refunds.refunded(ids)
        val credited = refunds.credited(ids)
        val cancelled = refunds.cancelled(ids)
        val toBillAgain = refunds.toBillAgain(ids)
        val waiting = upis.payableAt(ids, clock.nowMicros())
        val upiQrAvailable = gateway.payee() != null
        val messaged = messages.latest(ids)
        return bills.map {
            BillDetails(
                bill = it,
                payments = payments[it.id].orEmpty(),
                supplier = it.supplier ?: BillSupplier(legalName),
                site = siteDetails.getValue(it.siteId),
                staffNames = staffNames,
                advanceNumbers = advanceNumbers,
                receiptReferences = receiptReferences,
                chequeWaiting = it.id in chequeWaiting,
                refunded = refunded[it.id] ?: Paise.ZERO,
                credited = credited[it.id] ?: Paise.ZERO,
                cancelled = it.id in cancelled,
                toBillAgain = it.id in toBillAgain,
                upiWaiting = waiting[it.id],
                upiQrAvailable = upiQrAvailable,
                message = messaged[it.id],
            )
        }
    }

    private fun allowed() {
        entitlements.requireReadable(BillingFeatures.BILLS)
        policy.require(BillingPermissions.VIEW_BILLS, Purpose.BILLING)
    }

    private fun visible(bill: Bill): Boolean = policy.allows(BillingPermissions.VIEW_BILLS, bill.siteId)
}

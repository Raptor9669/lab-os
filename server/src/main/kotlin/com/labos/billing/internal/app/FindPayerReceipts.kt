package com.labos.billing.internal.app

import com.labos.billing.BillId
import com.labos.billing.internal.BillingFeatures
import com.labos.billing.internal.BillingPermissions
import com.labos.billing.internal.db.BillRepository
import com.labos.billing.internal.db.DueRepository
import com.labos.billing.internal.db.PayerDue
import com.labos.billing.internal.db.PayerReceiptRepository
import com.labos.billing.internal.db.PayerReceiptView
import com.labos.billing.internal.db.Voucher
import com.labos.billing.internal.domain.PayerReceipt
import com.labos.platform.Entitlements
import com.labos.platform.Listing
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import com.labos.platform.SiteId
import com.labos.platform.Sites
import com.labos.platform.StaffNames
import com.labos.platform.UserId
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

/** A payer's receipt with what its screen shows besides: each bill's number and patient, and who acted. */
internal data class PayerReceiptDetails(
    val receipt: PayerReceipt,
    val vouchers: Map<BillId, Voucher>,
    val staffNames: Map<UserId, String>,
)

/** Payers' receipts, and what each payer owes, to the staff who work at every site they concern (ADR-136). */
@Service
internal class FindPayerReceipts(
    private val entitlements: Entitlements,
    private val policy: Policy,
    private val sites: Sites,
    private val receipts: PayerReceiptRepository,
    private val bills: BillRepository,
    private val dues: DueRepository,
    private val names: StaffNames,
) {
    @Transactional(readOnly = true)
    fun get(id: UUID): PayerReceiptDetails {
        allowed()
        val receipt = receipts.find(id) ?: throw ResourceNotFound("payer-receipt")
        val visible = visible().toSet()
        if (bills.find(receipt.lines.map { it.billId }).any { it.siteId !in visible }) throw ResourceNotFound("payer-receipt")
        return details(listOf(receipt)).single()
    }

    /** The newest receipts [view] shows, at most [MAX_LISTED]. */
    @Transactional(readOnly = true)
    fun newest(view: PayerReceiptView): Listing<PayerReceiptDetails> {
        allowed()
        return Listing.first(MAX_LISTED) { receipts.newest(visible(), view, it) }.map(::details)
    }

    /** What is due from each payer, by the rate card their bills name, the most first. */
    @Transactional(readOnly = true)
    fun payers(): List<PayerDue> {
        allowed()
        return dues.byPayer(visible())
    }

    /** [receipts] as their screen shows them; also for one just recorded. */
    @Transactional(readOnly = true)
    fun details(receipts: List<PayerReceipt>): List<PayerReceiptDetails> {
        val vouchers = bills.vouchers(receipts.flatMap { it.lines }.map { it.billId }.toSet())
        val people = receipts.flatMap { listOfNotNull(it.recordedBy, it.settledBy, it.reversedBy, it.certificate?.by) }.toSet()
        val staffNames = if (people.isEmpty()) emptyMap() else names.of(people)
        return receipts.map { receipt -> PayerReceiptDetails(receipt, vouchers, staffNames) }
    }

    private fun visible(): List<SiteId> = sites.all().map { it.id }.filter { policy.allows(BillingPermissions.MANAGE_RECEIPTS, it) }

    private fun allowed() {
        entitlements.requireReadable(BillingFeatures.BILLS)
        policy.require(BillingPermissions.MANAGE_RECEIPTS, Purpose.BILLING)
    }

    private companion object {
        const val MAX_LISTED = 200
    }
}

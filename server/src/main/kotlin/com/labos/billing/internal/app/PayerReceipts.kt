package com.labos.billing.internal.app

import com.labos.billing.BillId
import com.labos.billing.PaymentId
import com.labos.billing.internal.BillingFeatures
import com.labos.billing.internal.BillingPermissions
import com.labos.billing.internal.db.BillRepository
import com.labos.billing.internal.db.DueRepository
import com.labos.billing.internal.db.PayerReceiptRepository
import com.labos.billing.internal.db.PaymentRepository
import com.labos.billing.internal.db.RefundRepository
import com.labos.billing.internal.db.UpiRequestRepository
import com.labos.billing.internal.domain.Bill
import com.labos.billing.internal.domain.BillCancelled
import com.labos.billing.internal.domain.InvalidPayerReceipt
import com.labos.billing.internal.domain.PayerReceipt
import com.labos.billing.internal.domain.PayerReceiptForm
import com.labos.billing.internal.domain.PayerReceiptLine
import com.labos.billing.internal.domain.PayerReceiptSettled
import com.labos.billing.internal.domain.PayerReceiptStatus
import com.labos.billing.internal.domain.PayerReceiptTerms
import com.labos.billing.internal.domain.Payment
import com.labos.billing.internal.domain.PaymentMethod
import com.labos.billing.internal.domain.RefundPending
import com.labos.billing.internal.domain.TaxCertificate
import com.labos.platform.ActorContext
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.Entitlements
import com.labos.platform.FieldError
import com.labos.platform.Ids
import com.labos.platform.Paise
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import com.labos.platform.StaleVersion
import com.labos.platform.UserId
import com.labos.platform.nowMicros
import com.labos.platform.todayInIst
import com.labos.platform.total
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Instant
import java.util.UUID

/**
 * A payer's money for one bill or many (REQ-BILL-020, ADR-136): a bank transfer, whose payments are
 * recorded at once, or a cheque, whose payments wait until the bank clears it, each with the tax the
 * payer deducted at source. Accounts and the lab admin record them, since tax deducted settles a bill
 * with no money to show for it. While a cheque waits, its bills take nothing else.
 */
@Service
internal class PayerReceipts(
    private val entitlements: Entitlements,
    private val policy: Policy,
    private val bills: BillRepository,
    private val paymentRecords: PaymentRepository,
    private val receipts: PayerReceiptRepository,
    private val refunds: RefundRepository,
    private val upis: UpiRequestRepository,
    private val dues: DueRepository,
    private val money: DeskMoney,
    private val recorder: PaymentRecorder,
    private val auditLog: AuditLog,
    private val clock: Clock,
) {
    @Transactional
    fun record(form: PayerReceiptForm): PayerReceipt = record(form, BillingPermissions.MANAGE_RECEIPTS)

    /**
     * Records one UPI or card payment at the desk that covers several bills, such as a couple's
     * (ADR-139). It brings money and a reference of its own, so whoever takes payments may record it.
     */
    @Transactional
    fun recordAtDesk(form: PayerReceiptForm): PayerReceipt {
        require(form.method in AT_DESK && form.lines.all { it.tax == Paise.ZERO }) { "The desk records UPI and card payments, without tax" }
        if (form.lines.size !in SHARED_BILLS) throw InvalidPayerReceipt(listOf(FieldError("lines", "Size")))
        return record(form, BillingPermissions.TAKE_PAYMENTS)
    }

    private fun record(
        form: PayerReceiptForm,
        permission: String,
    ): PayerReceipt {
        allowed(permission)
        val (written, problems) = PayerReceiptTerms.checked(form, clock.todayInIst())
        if (problems.isNotEmpty()) throw InvalidPayerReceipt(problems)
        val found = visible(written.lines.map { it.billId }, permission)
        // What is due on each bill, and what waits for it, stay true under its payer's lock until this is recorded.
        money.lockPayers(found.values.map { it.patientId })
        val errors = listOfNotNull(referenceProblem(written)) + lineProblems(written.lines, found)
        if (errors.isNotEmpty()) throw InvalidPayerReceipt(errors)
        val now = clock.nowMicros()
        val me = currentUser()
        val cheque = written.method == PaymentMethod.CHEQUE
        val receipt =
            PayerReceipt(
                id = Ids.new(),
                payerName = written.payerName,
                method = written.method,
                reference = written.reference,
                bankName = written.bankName,
                datedOn = written.datedOn,
                lines = written.lines,
                status = if (cheque) PayerReceiptStatus.WAITING else PayerReceiptStatus.RECORDED,
                recordedAt = now,
                recordedBy = me,
                settledAt = if (cheque) null else now,
                settledBy = if (cheque) null else me,
            )
        receipts.insert(receipt)
        record("billing.payer-receipt.recorded", receipt)
        if (!cheque) pay(receipt, found, me, now)
        return receipt
    }

    /** Records that the bank cleared cheque [id], at [version]: its bills get their payments. */
    @Transactional
    fun clear(
        id: UUID,
        version: Int,
    ): PayerReceipt {
        val (receipt, found) = waiting(id, version)
        val me = currentUser()
        val now = clock.nowMicros()
        val cleared = receipt.settled(PayerReceiptStatus.RECORDED, me, now)
        receipts.update(cleared)
        record("billing.payer-receipt.cleared", cleared)
        pay(cleared, found, me, now)
        return cleared
    }

    /** Records that the bank returned cheque [id], at [version], and why: its bills are due as before. */
    @Transactional
    fun returned(
        id: UUID,
        version: Int,
        reason: String,
    ): PayerReceipt {
        val (receipt, _) = waiting(id, version)
        val why = reason.trim()
        PayerReceiptTerms.text("reason", why, PayerReceiptTerms.MAX_REASON)?.let { throw InvalidPayerReceipt(listOf(it)) }
        val returned = receipt.settled(PayerReceiptStatus.RETURNED, currentUser(), clock.nowMicros(), why)
        receipts.update(returned)
        record("billing.payer-receipt.returned", returned)
        return returned
    }

    /**
     * Takes receipt [id], at [version], off its bills, which are due again: its money was put on the wrong
     * ones, or the bank took it back after it was in (ADR-139). It is for those who approve refunds, as
     * reversing one payment is, and counts in the day of who recorded the payments.
     */
    @Transactional
    fun reverse(
        id: UUID,
        version: Int,
        reason: String,
    ): PayerReceipt {
        allowed()
        policy.require(BillingPermissions.APPROVE_REFUNDS, Purpose.BILLING)
        val (receipt, found) = found(id)
        if (found.values.any { !policy.allows(BillingPermissions.APPROVE_REFUNDS, it.siteId) }) throw ResourceNotFound("payer-receipt")
        if (receipt.version != version) throw StaleVersion()
        if (receipt.status != PayerReceiptStatus.RECORDED) throw PayerReceiptSettled()
        val why = reason.trim()
        PayerReceiptTerms.text("reason", why, PayerReceiptTerms.MAX_REASON)?.let { throw InvalidPayerReceipt(listOf(it)) }
        money.lockPayers(found.values.map { it.patientId })
        val standing = paymentRecords.ofReceipt(receipt.id).filter { it.reversedAt == null }
        requireTheirs(found.keys, standing)
        val now = clock.nowMicros()
        standing
            .map { found.getValue(it.billId).siteId to it.receivedBy }
            .distinct()
            .sortedBy { it.toString() }
            .forEach { (site, taker) -> money.checkDayOpen(site, taker, now) }
        standing.forEach { payment ->
            paymentRecords.reverse(payment.id, now)
            dues.raise(payment.billId, payment.amount)
        }
        val reversed = receipt.reversed(currentUser(), now, why)
        receipts.update(reversed)
        record("billing.payer-receipt.reversed", reversed)
        return reversed
    }

    /** Refuses to take [payments] off [bills] when one is cancelled, has a refund waiting, or gave back more than would be left. */
    private fun requireTheirs(
        bills: Set<BillId>,
        payments: List<Payment>,
    ) {
        if (refunds.cancelled(bills).isNotEmpty()) throw BillCancelled()
        if (bills.any { refunds.isWaiting(it, null) }) throw RefundPending()
        val refunded = refunds.refunded(bills)
        val taken = payments.filter { it.method != PaymentMethod.TAX_DEDUCTED }.groupBy({ it.billId }, { it.amount })
        val short =
            taken.any { (bill, amounts) ->
                paymentRecords.paid(bill) - paymentRecords.taxDeducted(bill) - amounts.total() < (refunded[bill] ?: Paise.ZERO)
            }
        if (short) throw InvalidPayerReceipt(listOf(FieldError("lines", "Refunded")))
    }

    /** Records [number], the payer's certificate of the tax deducted on receipt [id], at [version]; again, to correct it. */
    @Transactional
    fun certify(
        id: UUID,
        version: Int,
        number: String,
    ): PayerReceipt {
        allowed()
        val (receipt, _) = found(id)
        if (receipt.version != version) throw StaleVersion()
        if (receipt.status != PayerReceiptStatus.RECORDED || receipt.tax == Paise.ZERO) throw PayerReceiptSettled()
        val certificate = number.trim()
        PayerReceiptTerms.text("number", certificate, PayerReceiptTerms.MAX_CERTIFICATE)?.let { throw InvalidPayerReceipt(listOf(it)) }
        val certified =
            receipt.copy(certificate = TaxCertificate(certificate, clock.nowMicros(), currentUser()), version = receipt.version + 1)
        receipts.update(certified)
        record("billing.payer-receipt.certified", certified)
        return certified
    }

    /** Cheque [id] waiting for the bank, at [version], with its bills, whose payers are locked. */
    private fun waiting(
        id: UUID,
        version: Int,
    ): Pair<PayerReceipt, Map<BillId, Bill>> {
        allowed()
        val (receipt, found) = found(id)
        if (receipt.version != version) throw StaleVersion()
        if (receipt.status != PayerReceiptStatus.WAITING) throw PayerReceiptSettled()
        money.lockPayers(found.values.map { it.patientId })
        return receipt to found
    }

    /** Receipt [id] with its bills, when the staff member works at every one's site: otherwise it is none to them. */
    private fun found(id: UUID): Pair<PayerReceipt, Map<BillId, Bill>> {
        val receipt = receipts.find(id) ?: throw ResourceNotFound("payer-receipt")
        val found = visible(receipt.lines.map { it.billId })
        if (found.size != receipt.lines.size) throw ResourceNotFound("payer-receipt")
        return receipt to found
    }

    private fun visible(
        ids: List<BillId>,
        permission: String = BillingPermissions.MANAGE_RECEIPTS,
    ): Map<BillId, Bill> =
        bills.find(ids).filter { policy.allows(permission, it.siteId) }.associateBy { it.id }

    private fun referenceProblem(form: PayerReceiptForm): FieldError? {
        val reference = form.reference ?: return null
        val used =
            when (form.method) {
                PaymentMethod.CHEQUE -> receipts.isChequeRecorded(checkNotNull(form.bankName), reference)
                else -> money.isRecorded(reference)
            }
        return if (used) FieldError("reference", "Used") else null
    }

    /** Why each line's bill can't take it, at the line's place. */
    private fun lineProblems(
        lines: List<PayerReceiptLine>,
        found: Map<BillId, Bill>,
    ): List<FieldError> {
        val closed = closed(found.keys.toList())
        val seen = HashSet<BillId>()
        return lines.mapIndexedNotNull { index, line ->
            val bill = found[line.billId]
            when {
                bill == null -> FieldError("lines[$index].billId", "Unknown")
                !seen.add(bill.id) -> FieldError("lines[$index].billId", "Duplicate")
                bill.id in closed -> FieldError("lines[$index].billId", closed.getValue(bill.id))
                else -> amountProblem("lines[$index]", line, bill)
            }
        }
    }

    /** Those of [bills] that take no money now, each with the first reason of: cancelled, a refund, a UPI QR or a cheque waiting. */
    private fun closed(bills: List<BillId>): Map<BillId, String> =
        buildMap {
            receipts.waitingFor(bills).forEach { put(it, "ChequeWaiting") }
            upis.payableAt(bills, clock.nowMicros()).keys.forEach { put(it, "UpiWaiting") }
            bills.filter { refunds.isWaiting(it, null) }.forEach { put(it, "RefundWaiting") }
            refunds.cancelled(bills).forEach { put(it, "Cancelled") }
        }

    /** Why [line] at [place] can't settle that much of [bill]. */
    private fun amountProblem(
        place: String,
        line: PayerReceiptLine,
        bill: Bill,
    ): FieldError? =
        when {
            line.amount < Paise.ZERO || line.settles <= Paise.ZERO -> FieldError("$place.amountPaise", "Size")
            line.tax < Paise.ZERO -> FieldError("$place.taxPaise", "Size")
            line.settles > dues.on(bill.id) -> FieldError("$place.amountPaise", "MoreThanDue")
            else -> null
        }

    /** Puts [receipt]'s money and tax on its [bills] as payments, taken by [by] at [at]. */
    private fun pay(
        receipt: PayerReceipt,
        bills: Map<BillId, Bill>,
        by: UserId,
        at: Instant,
    ) {
        // Each site's day in turn, in one order, so two receipts never wait on each other.
        bills.values.map { it.siteId }.distinct().sortedBy { it.value }.forEach { money.checkDayOpen(it, by, at) }
        receipt.lines.forEach { line ->
            val bill = bills.getValue(line.billId)
            pay(receipt, bill, receipt.method, line.amount, by, at)
            pay(receipt, bill, PaymentMethod.TAX_DEDUCTED, line.tax, by, at)
        }
    }

    private fun pay(
        receipt: PayerReceipt,
        bill: Bill,
        method: PaymentMethod,
        amount: Paise,
        by: UserId,
        at: Instant,
    ) {
        if (amount == Paise.ZERO) return
        val payment =
            Payment(
                id = PaymentId(Ids.new()),
                billId = bill.id,
                patientId = bill.patientId,
                method = method,
                amount = amount,
                reference = null,
                receivedAt = at,
                receivedBy = by,
                payerReceiptId = receipt.id,
            )
        paymentRecords.insert(payment)
        dues.settle(bill.id, amount)
        recorder.recorded(bill, payment, dues.on(bill.id))
    }

    private fun allowed(permission: String = BillingPermissions.MANAGE_RECEIPTS) {
        entitlements.require(BillingFeatures.BILLS)
        policy.require(permission, Purpose.BILLING)
    }

    private fun currentUser(): UserId = checkNotNull(ActorContext.current().userId) { "A staff member records a payer's money" }

    private fun record(
        action: String,
        receipt: PayerReceipt,
    ) {
        auditLog.record(
            AuditEntry(
                action,
                "billing.payer-receipt",
                receipt.id,
                Purpose.BILLING,
                detail =
                    mapOf(
                        "method" to receipt.method,
                        "bills" to receipt.lines.size,
                        "moneyPaise" to receipt.money.value,
                        "taxPaise" to receipt.tax.value,
                    ),
            ),
        )
    }

    private companion object {
        /** What the desk takes for several bills at once. */
        val AT_DESK = setOf(PaymentMethod.UPI, PaymentMethod.CARD)

        /** How many bills one payment at the desk covers: a family's, not a company's. */
        val SHARED_BILLS = 2..20
    }
}

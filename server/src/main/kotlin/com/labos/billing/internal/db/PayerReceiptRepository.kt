package com.labos.billing.internal.db

import com.labos.billing.BillId
import com.labos.billing.internal.db.jooq.Tables.BILL
import com.labos.billing.internal.db.jooq.Tables.PAYER_RECEIPT
import com.labos.billing.internal.db.jooq.Tables.PAYER_RECEIPT_LINE
import com.labos.billing.internal.db.jooq.tables.records.PayerReceiptRecord
import com.labos.billing.internal.domain.PayerReceipt
import com.labos.billing.internal.domain.PayerReceiptLine
import com.labos.billing.internal.domain.PayerReceiptStatus
import com.labos.billing.internal.domain.PaymentMethod
import com.labos.billing.internal.domain.TaxCertificate
import com.labos.platform.Paise
import com.labos.platform.SiteId
import com.labos.platform.StaleVersion
import com.labos.platform.TenantContext
import com.labos.platform.UserId
import com.labos.platform.atUtc
import org.jooq.Condition
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import java.util.UUID

/** The current lab's payers' receipts and the bills each pays (ADR-136). */
@Repository
internal class PayerReceiptRepository(
    private val dsl: DSLContext,
) {
    fun insert(receipt: PayerReceipt) {
        val tenant = TenantContext.current().value
        dsl
            .insertInto(PAYER_RECEIPT)
            .set(PAYER_RECEIPT.ID, receipt.id)
            .set(PAYER_RECEIPT.TENANT_ID, tenant)
            .set(PAYER_RECEIPT.PAYER_NAME, receipt.payerName)
            .set(PAYER_RECEIPT.METHOD, receipt.method.code)
            .set(PAYER_RECEIPT.REFERENCE, receipt.reference)
            .set(PAYER_RECEIPT.BANK_NAME, receipt.bankName)
            .set(PAYER_RECEIPT.DATED_ON, receipt.datedOn)
            .set(PAYER_RECEIPT.MONEY_PAISE, receipt.money.value)
            .set(PAYER_RECEIPT.TAX_PAISE, receipt.tax.value)
            .set(PAYER_RECEIPT.STATUS, receipt.status.code)
            .set(PAYER_RECEIPT.RECORDED_AT, receipt.recordedAt.atUtc())
            .set(PAYER_RECEIPT.RECORDED_BY, receipt.recordedBy.value)
            .set(PAYER_RECEIPT.SETTLED_AT, receipt.settledAt?.atUtc())
            .set(PAYER_RECEIPT.SETTLED_BY, receipt.settledBy?.value)
            .set(PAYER_RECEIPT.VERSION, receipt.version)
            .execute()
        dsl
            .batchInsert(
                receipt.lines.map { line ->
                    dsl.newRecord(PAYER_RECEIPT_LINE).apply {
                        tenantId = tenant
                        payerReceiptId = receipt.id
                        billId = line.billId.value
                        amountPaise = line.amount.value
                        taxPaise = line.tax.value
                    }
                },
            ).execute()
    }

    /** Saves how [receipt] stands and its tax certificate, unless another change came first: then it is refused as stale. */
    fun update(receipt: PayerReceipt) {
        val updated =
            dsl
                .update(PAYER_RECEIPT)
                .set(PAYER_RECEIPT.STATUS, receipt.status.code)
                .set(PAYER_RECEIPT.SETTLED_AT, receipt.settledAt?.atUtc())
                .set(PAYER_RECEIPT.SETTLED_BY, receipt.settledBy?.value)
                .set(PAYER_RECEIPT.RETURN_REASON, receipt.returnReason)
                .set(PAYER_RECEIPT.REVERSED_AT, receipt.reversedAt?.atUtc())
                .set(PAYER_RECEIPT.REVERSED_BY, receipt.reversedBy?.value)
                .set(PAYER_RECEIPT.TAX_CERTIFICATE, receipt.certificate?.number)
                .set(PAYER_RECEIPT.TAX_CERTIFICATE_AT, receipt.certificate?.at?.atUtc())
                .set(PAYER_RECEIPT.TAX_CERTIFICATE_BY, receipt.certificate?.by?.value)
                .set(PAYER_RECEIPT.VERSION, receipt.version)
                .where(PAYER_RECEIPT.ID.eq(receipt.id))
                .and(PAYER_RECEIPT.VERSION.eq(receipt.version - 1))
                .execute()
        if (updated == 0) throw StaleVersion()
    }

    fun find(id: UUID): PayerReceipt? = all(PAYER_RECEIPT.ID.eq(id), 1).singleOrNull()

    /**
     * The newest receipts whose every bill is at [sites], at most [limit]: all of them, the cheques
     * waiting for the bank, or those whose tax has no certificate yet.
     */
    fun newest(
        sites: Collection<SiteId>,
        view: PayerReceiptView,
        limit: Int,
    ): List<PayerReceipt> {
        val elsewhere =
            dsl
                .selectOne()
                .from(PAYER_RECEIPT_LINE)
                .join(BILL)
                .on(BILL.ID.eq(PAYER_RECEIPT_LINE.BILL_ID))
                .where(PAYER_RECEIPT_LINE.PAYER_RECEIPT_ID.eq(PAYER_RECEIPT.ID))
                .and(BILL.SITE_ID.notIn(sites.map { it.value }))
        val viewed =
            when (view) {
                PayerReceiptView.ALL -> {
                    DSL.noCondition()
                }

                PayerReceiptView.CHEQUES_WAITING -> {
                    PAYER_RECEIPT.STATUS.eq(PayerReceiptStatus.WAITING.code)
                }

                PayerReceiptView.CERTIFICATES_WAITING -> {
                    PAYER_RECEIPT.STATUS
                        .eq(PayerReceiptStatus.RECORDED.code)
                        .and(PAYER_RECEIPT.TAX_PAISE.gt(0L))
                        .and(PAYER_RECEIPT.TAX_CERTIFICATE.isNull)
                }
            }
        return all(viewed.andNotExists(elsewhere), limit)
    }

    /** Which of [bills] a cheque waits for. */
    fun waitingFor(bills: Collection<BillId>): Set<BillId> =
        dsl
            .selectDistinct(PAYER_RECEIPT_LINE.BILL_ID)
            .from(PAYER_RECEIPT_LINE)
            .join(PAYER_RECEIPT)
            .on(PAYER_RECEIPT.ID.eq(PAYER_RECEIPT_LINE.PAYER_RECEIPT_ID))
            .where(PAYER_RECEIPT_LINE.BILL_ID.`in`(bills.map { it.value }))
            .and(PAYER_RECEIPT.STATUS.eq(PayerReceiptStatus.WAITING.code))
            .fetchSet { BillId(it.value1()) }

    /** The reference of each of [receipts]. */
    fun references(receipts: Set<UUID>): Map<UUID, String> =
        if (receipts.isEmpty()) {
            emptyMap()
        } else {
            dsl
                .select(PAYER_RECEIPT.ID, PAYER_RECEIPT.REFERENCE)
                .from(PAYER_RECEIPT)
                .where(PAYER_RECEIPT.ID.`in`(receipts))
                .and(PAYER_RECEIPT.REFERENCE.isNotNull)
                .fetch()
                .associate { (id, reference) -> id to checkNotNull(reference) }
        }

    /** Whether a transfer, UPI or card payment with this reference is already recorded for a payer, but for one reversed. */
    fun isRecorded(reference: String): Boolean =
        dsl.fetchExists(
            PAYER_RECEIPT,
            PAYER_RECEIPT.REFERENCE
                .eq(reference)
                .and(PAYER_RECEIPT.METHOD.ne(PaymentMethod.CHEQUE.code))
                .and(PAYER_RECEIPT.STATUS.ne(PayerReceiptStatus.REVERSED.code)),
        )

    /** Whether cheque [number] on [bank] is already recorded, but for one the bank returned or took back. */
    fun isChequeRecorded(
        bank: String,
        number: String,
    ): Boolean =
        dsl.fetchExists(
            PAYER_RECEIPT,
            PAYER_RECEIPT.METHOD
                .eq(PaymentMethod.CHEQUE.code)
                .and(DSL.lower(PAYER_RECEIPT.BANK_NAME).eq(bank.lowercase()))
                .and(PAYER_RECEIPT.REFERENCE.eq(number))
                .and(PAYER_RECEIPT.STATUS.notIn(PayerReceiptStatus.RETURNED.code, PayerReceiptStatus.REVERSED.code)),
        )

    private fun all(
        condition: Condition,
        limit: Int,
    ): List<PayerReceipt> {
        val receipts =
            dsl
                .selectFrom(PAYER_RECEIPT)
                .where(condition)
                .orderBy(PAYER_RECEIPT.RECORDED_AT.desc(), PAYER_RECEIPT.ID.desc())
                .limit(limit)
                .fetch()
        if (receipts.isEmpty()) return emptyList()
        val lines =
            dsl
                .selectFrom(PAYER_RECEIPT_LINE)
                .where(PAYER_RECEIPT_LINE.PAYER_RECEIPT_ID.`in`(receipts.map { it.id }))
                .orderBy(PAYER_RECEIPT_LINE.BILL_ID)
                .fetch()
                .groupBy({ it.payerReceiptId }) { PayerReceiptLine(BillId(it.billId), Paise(it.amountPaise), Paise(it.taxPaise)) }
        return receipts.map { toReceipt(it, lines.getValue(it.id)) }
    }

    private fun toReceipt(
        record: PayerReceiptRecord,
        lines: List<PayerReceiptLine>,
    ): PayerReceipt =
        PayerReceipt(
            id = record.id,
            payerName = record.payerName,
            method = PaymentMethod.fromCode(record.method),
            reference = record.reference,
            bankName = record.bankName,
            datedOn = record.datedOn,
            lines = lines,
            status = PayerReceiptStatus.fromCode(record.status),
            recordedAt = record.recordedAt.toInstant(),
            recordedBy = UserId(record.recordedBy),
            settledAt = record.settledAt?.toInstant(),
            settledBy = record.settledBy?.let(::UserId),
            returnReason = record.returnReason,
            reversedAt = record.reversedAt?.toInstant(),
            reversedBy = record.reversedBy?.let(::UserId),
            certificate =
                record.taxCertificate?.let {
                    TaxCertificate(it, checkNotNull(record.taxCertificateAt).toInstant(), UserId(checkNotNull(record.taxCertificateBy)))
                },
            version = record.version,
        )
}

/** Which payers' receipts a list shows. */
internal enum class PayerReceiptView(
    val code: String,
) {
    ALL("all"),

    /** Cheques the bank hasn't cleared or returned. */
    CHEQUES_WAITING("cheques-waiting"),

    /** Recorded with tax deducted, whose certificate hasn't come. */
    CERTIFICATES_WAITING("certificates-waiting"),
    ;

    companion object {
        fun fromCode(code: String): PayerReceiptView = entries.first { it.code == code }
    }
}

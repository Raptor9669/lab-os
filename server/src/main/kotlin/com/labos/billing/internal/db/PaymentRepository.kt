package com.labos.billing.internal.db

import com.labos.billing.AdvanceId
import com.labos.billing.BillId
import com.labos.billing.PaymentId
import com.labos.billing.internal.db.jooq.Tables.PAYMENT
import com.labos.billing.internal.db.jooq.tables.records.PaymentRecord
import com.labos.billing.internal.domain.Payment
import com.labos.billing.internal.domain.PaymentMethod
import com.labos.identity.PatientId
import com.labos.platform.Paise
import com.labos.platform.TenantContext
import com.labos.platform.UserId
import com.labos.platform.atUtc
import org.jooq.Condition
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import java.time.Instant
import java.util.UUID

/** What was paid on the lab's bills: each payment is kept, one reversed too (ADR-139). */
@Repository
internal class PaymentRepository(
    private val dsl: DSLContext,
) {
    fun insert(payment: Payment) {
        dsl
            .insertInto(PAYMENT)
            .set(PAYMENT.ID, payment.id.value)
            .set(PAYMENT.TENANT_ID, TenantContext.current().value)
            .set(PAYMENT.BILL_ID, payment.billId.value)
            .set(PAYMENT.PATIENT_ID, payment.patientId.value)
            .set(PAYMENT.METHOD, payment.method.code)
            .set(PAYMENT.AMOUNT_PAISE, payment.amount.value)
            .set(PAYMENT.REFERENCE, payment.reference)
            .set(PAYMENT.RECEIVED_AT, payment.receivedAt.atUtc())
            .set(PAYMENT.RECEIVED_BY, payment.receivedBy?.value)
            .set(PAYMENT.ADVANCE_ID, payment.advanceId?.value)
            .set(PAYMENT.PAYER_RECEIPT_ID, payment.payerReceiptId)
            .execute()
    }

    /** Marks payment [id] reversed at [at], unless it already was: from then on it pays nothing (ADR-139). */
    fun reverse(
        id: PaymentId,
        at: Instant,
    ) {
        val updated =
            dsl
                .update(PAYMENT)
                .set(PAYMENT.REVERSED_AT, at.atUtc())
                .where(PAYMENT.ID.eq(id.value))
                .and(PAYMENT.REVERSED_AT.isNull)
                .execute()
        check(updated == 1) { "Payment $id is reversed once" }
    }

    /** The payments payer's receipt [receipt] made, reversed or not. */
    fun ofReceipt(receipt: UUID): List<Payment> =
        dsl
            .selectFrom(PAYMENT)
            .where(PAYMENT.PAYER_RECEIPT_ID.eq(receipt))
            .orderBy(PAYMENT.ID)
            .fetch(::toPayment)

    /** Each of [bills]' payments, reversed ones included, oldest first. */
    fun ofBills(bills: Collection<BillId>): Map<BillId, List<Payment>> =
        if (bills.isEmpty()) {
            emptyMap()
        } else {
            dsl
                .selectFrom(PAYMENT)
                .where(PAYMENT.BILL_ID.`in`(bills.map { it.value }))
                .orderBy(PAYMENT.RECEIVED_AT, PAYMENT.ID)
                .fetch()
                .groupBy({ BillId(it.billId) }, ::toPayment)
        }

    /** What has been paid against [bill]; a reversed payment pays nothing. */
    fun paid(bill: BillId): Paise = sum(PAYMENT.BILL_ID.eq(bill.value))

    /** Of what has been paid against [bill], the tax a payer deducted, which brought no money (ADR-136). */
    fun taxDeducted(bill: BillId): Paise =
        sum(PAYMENT.BILL_ID.eq(bill.value).and(PAYMENT.METHOD.eq(PaymentMethod.TAX_DEDUCTED.code)))

    /** The cash taken for [bill]. */
    fun cashFor(bill: BillId): Paise = sum(PAYMENT.BILL_ID.eq(bill.value).and(PAYMENT.METHOD.eq(PaymentMethod.CASH.code)))

    /** The cash taken from [patients] from [from] until [until]. */
    fun cashFrom(
        patients: Collection<PatientId>,
        from: Instant,
        until: Instant,
    ): Paise =
        sum(
            PAYMENT.PATIENT_ID
                .`in`(patients.map { it.value })
                .and(PAYMENT.METHOD.eq(PaymentMethod.CASH.code))
                .and(PAYMENT.RECEIVED_AT.ge(from.atUtc()))
                .and(PAYMENT.RECEIVED_AT.lt(until.atUtc())),
        )

    /** Whether a payment with this reference is already recorded. */
    fun isRecorded(reference: String): Boolean = dsl.fetchExists(PAYMENT, PAYMENT.REFERENCE.eq(reference).and(PAYMENT.REVERSED_AT.isNull))

    /** The sum of the standing payments that meet [condition]: nothing when none do. */
    private fun sum(condition: Condition): Paise =
        Paise(
            dsl
                .select(DSL.sum(PAYMENT.AMOUNT_PAISE))
                .from(PAYMENT)
                .where(condition)
                .and(PAYMENT.REVERSED_AT.isNull)
                .fetchSingle()
                .value1()
                ?.longValueExact() ?: 0L,
        )

    private fun toPayment(record: PaymentRecord): Payment =
        Payment(
            id = PaymentId(record.id),
            billId = BillId(record.billId),
            patientId = PatientId(record.patientId),
            method = PaymentMethod.fromCode(record.method),
            amount = Paise(record.amountPaise),
            reference = record.reference,
            receivedAt = record.receivedAt.toInstant(),
            receivedBy = record.receivedBy?.let(::UserId),
            advanceId = record.advanceId?.let(::AdvanceId),
            payerReceiptId = record.payerReceiptId,
            reversedAt = record.reversedAt?.toInstant(),
        )
}

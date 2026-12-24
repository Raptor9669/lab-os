package com.labos.billing.internal.web

import com.labos.billing.BillId
import com.labos.billing.internal.BillingPermissions
import com.labos.billing.internal.app.FindPayerReceipts
import com.labos.billing.internal.app.PayerReceiptDetails
import com.labos.billing.internal.app.PayerReceipts
import com.labos.billing.internal.db.PayerReceiptView
import com.labos.billing.internal.domain.PayerReceipt
import com.labos.billing.internal.domain.PayerReceiptForm
import com.labos.billing.internal.domain.PayerReceiptLine
import com.labos.billing.internal.domain.PaymentMethod
import com.labos.billing.internal.web.api.PayerReceiptsApi
import com.labos.billing.internal.web.api.model.ChequeReturn
import com.labos.billing.internal.web.api.model.NewPayerReceipt
import com.labos.billing.internal.web.api.model.NewSharedPayment
import com.labos.billing.internal.web.api.model.NewTaxCertificate
import com.labos.billing.internal.web.api.model.PayerDueList
import com.labos.billing.internal.web.api.model.PayerReceiptList
import com.labos.billing.internal.web.api.model.PayerReceiptMethod
import com.labos.billing.internal.web.api.model.PayerReceiptReversal
import com.labos.billing.internal.web.api.model.PayerReceiptStatus
import com.labos.billing.internal.web.api.model.TaxCertificate
import com.labos.platform.ETags
import com.labos.platform.Idempotency
import com.labos.platform.IdempotentResponse
import com.labos.platform.Paise
import com.labos.platform.Purpose
import com.labos.platform.Requires
import com.labos.platform.atUtc
import com.labos.platform.execute
import com.labos.platform.todayInIst
import org.springframework.core.convert.converter.Converter
import org.springframework.http.HttpHeaders
import org.springframework.http.ResponseEntity
import org.springframework.stereotype.Component
import org.springframework.web.bind.annotation.RestController
import java.net.URI
import java.time.Clock
import java.time.LocalDate
import java.util.UUID
import com.labos.billing.internal.web.api.model.BillPatient as BillPatientView
import com.labos.billing.internal.web.api.model.PayerDue as PayerDueView
import com.labos.billing.internal.web.api.model.PayerReceipt as PayerReceiptResponse
import com.labos.billing.internal.web.api.model.PayerReceiptLine as PayerReceiptLineView
import com.labos.billing.internal.web.api.model.PayerReceiptView as PayerReceiptViewName

/** Payers' money for one bill or many (contract: contracts/openapi/billing/billing.yaml, ADR-136). */
@RestController
internal class PayerReceiptController(
    private val payerReceipts: PayerReceipts,
    private val find: FindPayerReceipts,
    private val idempotency: Idempotency,
    private val clock: Clock,
) : PayerReceiptsApi {
    @Requires(BillingPermissions.MANAGE_RECEIPTS, Purpose.BILLING)
    override fun createPayerReceipt(
        idempotencyKey: UUID,
        newPayerReceipt: NewPayerReceipt,
    ): ResponseEntity<PayerReceiptResponse> =
        idempotency
            .execute(idempotencyKey, CREATE, newPayerReceipt) {
                IdempotentResponse.created(view(payerReceipts.record(newPayerReceipt.toForm())))
            }.toResponseEntity { location(URI.create("$RECEIPTS/${it.id}")).header(HttpHeaders.ETAG, ETags.of(it.version)) }

    @Requires(BillingPermissions.MANAGE_RECEIPTS, Purpose.BILLING)
    override fun listPayerReceipts(view: PayerReceiptViewName?): ResponseEntity<PayerReceiptList> {
        val shown = view?.let { PayerReceiptView.fromCode(it.value) } ?: PayerReceiptView.ALL
        return find.newest(shown).let { listed ->
            ResponseEntity.ok(PayerReceiptList(listed.items.map { it.toView() }, listed.more))
        }
    }

    @Requires(BillingPermissions.MANAGE_RECEIPTS, Purpose.BILLING)
    override fun getPayerReceipt(payerReceiptId: UUID): ResponseEntity<PayerReceiptResponse> = respond(find.get(payerReceiptId).toView())

    @Requires(BillingPermissions.MANAGE_RECEIPTS, Purpose.BILLING)
    override fun clearCheque(
        payerReceiptId: UUID,
        ifMatch: String,
    ): ResponseEntity<PayerReceiptResponse> = respond(view(payerReceipts.clear(payerReceiptId, ETags.expectedVersion(ifMatch))))

    @Requires(BillingPermissions.MANAGE_RECEIPTS, Purpose.BILLING)
    override fun returnCheque(
        payerReceiptId: UUID,
        ifMatch: String,
        chequeReturn: ChequeReturn,
    ): ResponseEntity<PayerReceiptResponse> =
        respond(view(payerReceipts.returned(payerReceiptId, ETags.expectedVersion(ifMatch), chequeReturn.reason)))

    @Requires(BillingPermissions.MANAGE_RECEIPTS, Purpose.BILLING)
    override fun reversePayerReceipt(
        payerReceiptId: UUID,
        ifMatch: String,
        payerReceiptReversal: PayerReceiptReversal,
    ): ResponseEntity<PayerReceiptResponse> =
        respond(view(payerReceipts.reverse(payerReceiptId, ETags.expectedVersion(ifMatch), payerReceiptReversal.reason)))

    @Requires(BillingPermissions.TAKE_PAYMENTS, Purpose.BILLING)
    override fun createSharedPayment(
        idempotencyKey: UUID,
        newSharedPayment: NewSharedPayment,
    ): ResponseEntity<PayerReceiptResponse> =
        idempotency
            .execute(idempotencyKey, SHARE, newSharedPayment) {
                IdempotentResponse.created(view(payerReceipts.recordAtDesk(newSharedPayment.toForm(clock.todayInIst()))))
            }.toResponseEntity()

    @Requires(BillingPermissions.MANAGE_RECEIPTS, Purpose.BILLING)
    override fun recordTaxCertificate(
        payerReceiptId: UUID,
        ifMatch: String,
        newTaxCertificate: NewTaxCertificate,
    ): ResponseEntity<PayerReceiptResponse> =
        respond(view(payerReceipts.certify(payerReceiptId, ETags.expectedVersion(ifMatch), newTaxCertificate.number)))

    @Requires(BillingPermissions.MANAGE_RECEIPTS, Purpose.BILLING)
    override fun listPayerDues(): ResponseEntity<PayerDueList> =
        ResponseEntity.ok(PayerDueList(find.payers().map { PayerDueView(it.rateCardName, it.count, it.due.value) }))

    private fun view(receipt: PayerReceipt): PayerReceiptResponse = find.details(listOf(receipt)).single().toView()

    private fun respond(receipt: PayerReceiptResponse): ResponseEntity<PayerReceiptResponse> =
        ResponseEntity.ok().eTag(ETags.of(receipt.version)).body(receipt)

    private companion object {
        const val RECEIPTS = "/api/v1/billing/payer-receipts"
        const val CREATE = "billing.payer-receipt.create"
        const val SHARE = "billing.shared-payment.create"
    }
}

private fun NewPayerReceipt.toForm(): PayerReceiptForm =
    PayerReceiptForm(
        payerName = payerName,
        method = PaymentMethod.fromCode(method.value),
        reference = reference,
        bankName = bankName,
        datedOn = datedOn,
        lines = lines.map { PayerReceiptLine(BillId(it.billId), Paise(it.amountPaise), Paise(it.taxPaise ?: 0)) },
    )

private fun NewSharedPayment.toForm(today: LocalDate): PayerReceiptForm =
    PayerReceiptForm(
        payerName = payerName,
        method = PaymentMethod.fromCode(method.value),
        reference = reference,
        bankName = null,
        datedOn = today,
        lines = lines.map { PayerReceiptLine(BillId(it.billId), Paise(it.amountPaise), Paise.ZERO) },
    )

private fun PayerReceiptDetails.toView(): PayerReceiptResponse =
    PayerReceiptResponse(
        id = receipt.id,
        payerName = receipt.payerName,
        method = PayerReceiptMethod.forValue(receipt.method.code),
        reference = receipt.reference,
        bankName = receipt.bankName,
        datedOn = receipt.datedOn,
        moneyPaise = receipt.money.value,
        taxPaise = receipt.tax.value,
        status = PayerReceiptStatus.forValue(receipt.status.code),
        lines =
            receipt.lines.map { line ->
                val voucher = vouchers.getValue(line.billId)
                PayerReceiptLineView(
                    billId = line.billId.value,
                    number = voucher.number,
                    patient =
                        BillPatientView(id = voucher.patientId.value, number = voucher.patientNumber, fullName = voucher.patientName),
                    amountPaise = line.amount.value,
                    taxPaise = line.tax.value,
                )
            },
        recordedAt = receipt.recordedAt.atUtc(),
        recordedBy = staffNames[receipt.recordedBy],
        settledAt = receipt.settledAt?.atUtc(),
        settledBy = receipt.settledBy?.let(staffNames::get),
        returnReason = receipt.returnReason,
        reversedAt = receipt.reversedAt?.atUtc(),
        reversedBy = receipt.reversedBy?.let(staffNames::get),
        taxCertificate =
            receipt.certificate?.let {
                TaxCertificate(number = it.number, recordedAt = it.at.atUtc(), recordedBy = staffNames[it.by])
            },
        version = receipt.version,
    )

/** Reads the list's view as the contract writes it. */
@Component
internal class PayerReceiptViewConverter : Converter<String, PayerReceiptViewName> {
    override fun convert(source: String): PayerReceiptViewName = PayerReceiptViewName.forValue(source)
}

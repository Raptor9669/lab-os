package com.labos.billing.internal.web

import com.labos.billing.BillId
import com.labos.billing.internal.BillingPermissions
import com.labos.billing.internal.app.FindBills
import com.labos.billing.internal.app.IssueBill
import com.labos.billing.internal.app.MessageBills
import com.labos.billing.internal.app.TakePayment
import com.labos.billing.internal.app.UnbilledVisits
import com.labos.billing.internal.app.subtotal
import com.labos.billing.internal.domain.RegisterPeriod
import com.labos.billing.internal.web.api.BillsApi
import com.labos.billing.internal.web.api.model.Bill
import com.labos.billing.internal.web.api.model.BillList
import com.labos.billing.internal.web.api.model.NewBill
import com.labos.billing.internal.web.api.model.NewPayment
import com.labos.billing.internal.web.api.model.UnbilledVisit
import com.labos.billing.internal.web.api.model.UnbilledVisitList
import com.labos.orders.VisitId
import com.labos.platform.Idempotency
import com.labos.platform.IdempotentResponse
import com.labos.platform.Purpose
import com.labos.platform.Requires
import com.labos.platform.SiteId
import com.labos.platform.execute
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.RestController
import java.net.URI
import java.time.LocalDate
import java.util.UUID
import com.labos.billing.internal.web.api.model.BillPatient as BillPatientView

/** Visits' Bills of Supply and their payments (contract: contracts/openapi/billing/billing.yaml, ADR-040). */
@RestController
internal class BillController(
    private val issueBill: IssueBill,
    private val takePayment: TakePayment,
    private val findBills: FindBills,
    private val unbilled: UnbilledVisits,
    private val messageBills: MessageBills,
    private val idempotency: Idempotency,
) : BillsApi {
    @Requires(BillingPermissions.CREATE_BILLS, Purpose.BILLING)
    override fun createBill(
        idempotencyKey: UUID,
        newBill: NewBill,
    ): ResponseEntity<Bill> =
        idempotency
            .execute(idempotencyKey, CREATE_BILL, newBill) {
                IdempotentResponse.created(findBills.details(listOf(issueBill.issue(VisitId(newBill.visitId)))).single().toView())
            }.toResponseEntity { bill -> location(URI.create("$BILLS/${bill.id}")) }

    @Requires(BillingPermissions.TAKE_PAYMENTS, Purpose.BILLING)
    override fun createPayment(
        billId: UUID,
        idempotencyKey: UUID,
        newPayment: NewPayment,
    ): ResponseEntity<Bill> =
        idempotency
            // The key covers the bill as well as the body, so a key used on one bill can't pay another.
            .execute(idempotencyKey, CREATE_PAYMENT, mapOf("billId" to billId, "payment" to newPayment)) {
                IdempotentResponse.created(
                    findBills.details(listOf(takePayment.take(BillId(billId), newPayment.toForm()))).single().toView(),
                )
            }.toResponseEntity()

    @Requires(BillingPermissions.CREATE_BILLS, Purpose.BILLING)
    override fun sendBillMessage(
        billId: UUID,
        idempotencyKey: UUID,
    ): ResponseEntity<Bill> =
        idempotency
            .execute(idempotencyKey, SEND_MESSAGE, mapOf("billId" to billId)) {
                IdempotentResponse.created(findBills.details(listOf(messageBills.send(BillId(billId)))).single().toView())
            }.toResponseEntity()

    @Requires(BillingPermissions.VIEW_BILLS, Purpose.BILLING)
    override fun getBill(billId: UUID): ResponseEntity<Bill> = ResponseEntity.ok(findBills.get(BillId(billId)).toView())

    @Requires(BillingPermissions.VIEW_BILLS, Purpose.BILLING)
    override fun listVisitBills(visitId: UUID): ResponseEntity<BillList> =
        ResponseEntity.ok(BillList(findBills.ofVisit(VisitId(visitId)).map { it.toView() }))

    @Requires(BillingPermissions.CREATE_BILLS, Purpose.BILLING)
    override fun listUnbilledVisits(
        siteId: UUID,
        from: LocalDate,
        until: LocalDate,
    ): ResponseEntity<UnbilledVisitList> =
        ResponseEntity.ok(
            UnbilledVisitList(
                unbilled.at(SiteId(siteId), RegisterPeriod(from, until)).map { visit ->
                    UnbilledVisit(
                        visitId = visit.id.value,
                        number = visit.number,
                        patient =
                            BillPatientView(id = visit.patientId.value, number = visit.patientNumber, fullName = visit.patientName),
                        tests = visit.items.map { it.testName },
                        unbilledPaise = visit.subtotal().value,
                        rateCard = visit.rateCard?.name,
                    )
                },
            ),
        )

    private companion object {
        const val BILLS = "/api/v1/billing/bills"
        const val CREATE_BILL = "billing.bill.create"
        const val CREATE_PAYMENT = "billing.payment.create"
        const val SEND_MESSAGE = "billing.bill.message"
    }
}

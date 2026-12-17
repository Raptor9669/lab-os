package com.labos.billing.internal.web

import com.labos.billing.DiscountId
import com.labos.billing.internal.BillingPermissions
import com.labos.billing.internal.app.DiscountDetails
import com.labos.billing.internal.app.FindDiscounts
import com.labos.billing.internal.app.VisitDiscounts
import com.labos.billing.internal.domain.Discount
import com.labos.billing.internal.domain.DiscountForm
import com.labos.billing.internal.web.api.DiscountsApi
import com.labos.billing.internal.web.api.model.DiscountList
import com.labos.billing.internal.web.api.model.DiscountRefusal
import com.labos.billing.internal.web.api.model.NewDiscount
import com.labos.orders.VisitId
import com.labos.platform.ETags
import com.labos.platform.Idempotency
import com.labos.platform.IdempotentResponse
import com.labos.platform.Paise
import com.labos.platform.Purpose
import com.labos.platform.Requires
import com.labos.platform.atUtc
import com.labos.platform.execute
import org.springframework.http.HttpHeaders
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.RestController
import java.util.UUID
import com.labos.billing.internal.web.api.model.Discount as DiscountView
import com.labos.billing.internal.web.api.model.DiscountStatus as DiscountStatusView
import com.labos.billing.internal.web.api.model.DiscountVisit as DiscountVisitView

/** Visits' discounts and their approval (contract: contracts/openapi/billing/billing.yaml, ADR-053). */
@RestController
internal class DiscountController(
    private val visitDiscounts: VisitDiscounts,
    private val findDiscounts: FindDiscounts,
    private val idempotency: Idempotency,
) : DiscountsApi {
    @Requires(BillingPermissions.VIEW_BILLS, Purpose.BILLING)
    override fun listVisitDiscounts(visitId: UUID): ResponseEntity<DiscountList> =
        ResponseEntity.ok(DiscountList(findDiscounts.ofVisit(VisitId(visitId)).map { it.toView() }))

    @Requires(BillingPermissions.REQUEST_DISCOUNTS, Purpose.BILLING)
    override fun createDiscount(
        idempotencyKey: UUID,
        newDiscount: NewDiscount,
    ): ResponseEntity<DiscountView> =
        idempotency
            .execute(idempotencyKey, CREATE_DISCOUNT, newDiscount) {
                val form = DiscountForm(newDiscount.percent, newDiscount.amountPaise?.let(::Paise), newDiscount.reason)
                IdempotentResponse.created(view(visitDiscounts.request(VisitId(newDiscount.visitId), form)))
            }.toResponseEntity { discount -> header(HttpHeaders.ETAG, ETags.of(discount.version)) }

    @Requires(BillingPermissions.APPROVE_DISCOUNTS, Purpose.BILLING)
    override fun listPendingDiscounts(): ResponseEntity<DiscountList> =
        ResponseEntity.ok(DiscountList(findDiscounts.pending().map { it.toView() }))

    @Requires(BillingPermissions.APPROVE_DISCOUNTS, Purpose.BILLING)
    override fun approveDiscount(
        discountId: UUID,
        ifMatch: String,
    ): ResponseEntity<DiscountView> = respond(visitDiscounts.approve(DiscountId(discountId), ETags.expectedVersion(ifMatch)))

    @Requires(BillingPermissions.APPROVE_DISCOUNTS, Purpose.BILLING)
    override fun refuseDiscount(
        discountId: UUID,
        ifMatch: String,
        discountRefusal: DiscountRefusal,
    ): ResponseEntity<DiscountView> =
        respond(visitDiscounts.refuse(DiscountId(discountId), ETags.expectedVersion(ifMatch), discountRefusal.note))

    @Requires(BillingPermissions.REQUEST_DISCOUNTS, Purpose.BILLING)
    override fun withdrawDiscount(
        discountId: UUID,
        ifMatch: String,
    ): ResponseEntity<DiscountView> = respond(visitDiscounts.withdraw(DiscountId(discountId), ETags.expectedVersion(ifMatch)))

    private fun view(discount: Discount): DiscountView = findDiscounts.details(listOf(discount)).single().toView()

    private fun respond(discount: Discount): ResponseEntity<DiscountView> =
        ResponseEntity.ok().header(HttpHeaders.ETAG, ETags.of(discount.version)).body(view(discount))

    private companion object {
        const val CREATE_DISCOUNT = "billing.discount.create"
    }
}

internal fun DiscountDetails.toView(): DiscountView =
    DiscountView(
        id = discount.id.value,
        visit = DiscountVisitView(id = discount.visitId.value, number = discount.visitNumber),
        status = DiscountStatusView.forValue(discount.status.code),
        subtotalPaise = discount.subtotal.value,
        amountPaise = discount.amount.value,
        percent = discount.percent,
        reason = discount.reason,
        requestedAt = discount.requestedAt.atUtc(),
        requestedBy = staffNames[discount.requestedBy],
        decidedAt = discount.decidedAt?.atUtc(),
        decidedBy = discount.decidedBy?.let(staffNames::get),
        note = discount.note,
        approvable = approvable,
        version = discount.version,
    )

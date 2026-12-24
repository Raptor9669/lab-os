package com.labos.billing.internal.web

import com.labos.billing.internal.BillingPermissions
import com.labos.billing.internal.app.CloseDays
import com.labos.billing.internal.app.DaySummary
import com.labos.billing.internal.domain.DayClose
import com.labos.billing.internal.domain.DayCloseForm
import com.labos.billing.internal.domain.DayTakings
import com.labos.billing.internal.domain.TillCash
import com.labos.billing.internal.web.api.DayClosesApi
import com.labos.billing.internal.web.api.model.DayCloseList
import com.labos.billing.internal.web.api.model.DayCloseSummary
import com.labos.billing.internal.web.api.model.NewDayClose
import com.labos.billing.internal.web.api.model.NewDayCloseFor
import com.labos.platform.Idempotency
import com.labos.platform.IdempotentResponse
import com.labos.platform.Paise
import com.labos.platform.Purpose
import com.labos.platform.Requires
import com.labos.platform.SiteDetails
import com.labos.platform.SiteId
import com.labos.platform.UserId
import com.labos.platform.atUtc
import com.labos.platform.execute
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.RestController
import java.time.LocalDate
import java.util.UUID
import com.labos.billing.internal.web.api.model.BillSite as BillSiteView
import com.labos.billing.internal.web.api.model.DayClose as DayCloseView
import com.labos.billing.internal.web.api.model.DayTakings as DayTakingsView
import com.labos.billing.internal.web.api.model.UnclosedDay as UnclosedDayView

/** Day-end closes (contract: contracts/openapi/billing/billing.yaml, ADR-056). */
@RestController
internal class DayCloseController(
    private val closeDays: CloseDays,
    private val idempotency: Idempotency,
) : DayClosesApi {
    @Requires(BillingPermissions.TAKE_PAYMENTS, Purpose.BILLING)
    override fun getDayCloseSummary(
        siteId: UUID,
        date: LocalDate,
    ): ResponseEntity<DayCloseSummary> = ResponseEntity.ok(closeDays.summary(SiteId(siteId), date).toView())

    @Requires(BillingPermissions.TAKE_PAYMENTS, Purpose.BILLING)
    override fun createDayClose(
        idempotencyKey: UUID,
        newDayClose: NewDayClose,
    ): ResponseEntity<DayCloseView> =
        idempotency
            .execute(idempotencyKey, CREATE_DAY_CLOSE, newDayClose) {
                created(closeDays.close(newDayClose.toForm()))
            }.toResponseEntity()

    @Requires(BillingPermissions.CLOSE_FOR_OTHERS, Purpose.BILLING)
    override fun createDayCloseFor(
        idempotencyKey: UUID,
        newDayCloseFor: NewDayCloseFor,
    ): ResponseEntity<DayCloseView> =
        idempotency
            .execute(idempotencyKey, CREATE_DAY_CLOSE_FOR, newDayCloseFor) {
                created(closeDays.closeFor(newDayCloseFor.toForm()))
            }.toResponseEntity()

    private fun created(summary: DaySummary): IdempotentResponse<DayCloseView> {
        val close = checkNotNull(summary.close)
        return IdempotentResponse.created(close.toView(summary.site, closeDays.namesOn(close)))
    }

    @Requires(BillingPermissions.VIEW_CLOSES, Purpose.BILLING)
    override fun listDayCloses(
        date: LocalDate,
        siteId: UUID?,
    ): ResponseEntity<DayCloseList> {
        val day = closeDays.ofDay(siteId?.let(::SiteId), date)
        return ResponseEntity.ok(
            DayCloseList(
                closes = day.closes.map { it.toView(day.sites.getValue(it.siteId), day.staffNames) },
                unclosed =
                    day.unclosed.map {
                        UnclosedDayView(
                            userId = it.userId.value,
                            site = it.site.toView(),
                            name = day.staffNames[it.userId],
                            takings = it.takings.toView(),
                        )
                    },
            ),
        )
    }

    private companion object {
        const val CREATE_DAY_CLOSE = "billing.day-close.create"
        const val CREATE_DAY_CLOSE_FOR = "billing.day-close.create-for"
    }
}

private fun DaySummary.toView(): DayCloseSummary =
    DayCloseSummary(
        site = site.toView(),
        date = date,
        takings = takings.toView(),
        lastLeftPaise = lastLeft.value,
        close = close?.toView(site, emptyMap()),
    )

private fun NewDayClose.toForm(): DayCloseForm =
    DayCloseForm(
        siteId = SiteId(siteId),
        date = date,
        countedCash = Paise(countedCashPaise),
        countedUpi = Paise(countedUpiPaise),
        countedCard = Paise(countedCardPaise ?: 0),
        reason = reason,
        till = tillOf(openingFloatPaise, bankedCashPaise, handedOverPaise, handedOverTo),
    )

private fun NewDayCloseFor.toForm(): DayCloseForm =
    DayCloseForm(
        siteId = SiteId(siteId),
        date = date,
        countedCash = Paise(countedCashPaise),
        countedUpi = Paise(countedUpiPaise),
        countedCard = Paise(countedCardPaise ?: 0),
        reason = reason,
        till = tillOf(openingFloatPaise, bankedCashPaise, handedOverPaise, handedOverTo),
        forUser = UserId(userId),
    )

private fun tillOf(
    openingFloat: Long?,
    banked: Long?,
    handedOver: Long?,
    handedOverTo: UUID?,
): TillCash = TillCash(Paise(openingFloat ?: 0), Paise(banked ?: 0), Paise(handedOver ?: 0), handedOverTo?.let(::UserId))

private fun SiteDetails.toView(): BillSiteView = BillSiteView(id = id.value, code = code, name = name)

private fun DayClose.toView(
    site: SiteDetails,
    staffNames: Map<UserId, String>,
): DayCloseView =
    DayCloseView(
        id = id.value,
        site = site.toView(),
        date = date,
        closedAt = closedAt.atUtc(),
        closedBy = staffNames[userId],
        closedForThemBy = if (closedBy != userId) staffNames[closedBy] else null,
        openingFloatPaise = till.openingFloat.value,
        bankedCashPaise = till.banked.value,
        handedOverPaise = till.handedOver.value,
        handedOverTo = till.handedOverTo?.let(staffNames::get),
        cashLeftPaise = cashLeft.value,
        takings = takings.toView(),
        countedCashPaise = countedCash.value,
        countedUpiPaise = countedUpi.value,
        countedCardPaise = countedCard.value,
        cashDifferencePaise = cashDifference,
        upiDifferencePaise = upiDifference,
        cardDifferencePaise = cardDifference,
        reason = reason,
    )

private fun DayTakings.toView(): DayTakingsView =
    DayTakingsView(
        cashInPaise = cashIn.value,
        cashOutPaise = cashOut.value,
        upiInPaise = upiIn.value,
        upiOutPaise = upiOut.value,
        cardInPaise = cardIn.value,
        cardOutPaise = cardOut.value,
        bankInPaise = bankIn.value,
        bankOutPaise = bankOut.value,
        expectedCashPaise = expectedCash,
        expectedUpiPaise = expectedUpi,
        expectedCardPaise = expectedCard,
        billsCount = billsCount,
        billedPaise = billed.value,
        discountsPaise = discounts.value,
        duesPaise = dues.value,
        fromAdvancesPaise = fromAdvances.value,
        refundsCount = refundsCount,
    )

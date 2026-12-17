package com.labos.billing.internal.web

import com.labos.billing.internal.BillingPermissions
import com.labos.billing.internal.app.CloseDays
import com.labos.billing.internal.app.DaySummary
import com.labos.billing.internal.domain.DayClose
import com.labos.billing.internal.domain.DayCloseForm
import com.labos.billing.internal.domain.DayTakings
import com.labos.billing.internal.web.api.DayClosesApi
import com.labos.billing.internal.web.api.model.DayCloseList
import com.labos.billing.internal.web.api.model.DayCloseSummary
import com.labos.billing.internal.web.api.model.NewDayClose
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
                val form =
                    DayCloseForm(
                        siteId = SiteId(newDayClose.siteId),
                        date = newDayClose.date,
                        countedCash = Paise(newDayClose.countedCashPaise),
                        countedUpi = Paise(newDayClose.countedUpiPaise),
                        reason = newDayClose.reason,
                    )
                val summary = closeDays.close(form)
                IdempotentResponse.created(checkNotNull(summary.close).toView(summary.site, emptyMap()))
            }.toResponseEntity()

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
    }
}

private fun DaySummary.toView(): DayCloseSummary =
    DayCloseSummary(site = site.toView(), date = date, takings = takings.toView(), close = close?.toView(site, emptyMap()))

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
        takings = takings.toView(),
        countedCashPaise = countedCash.value,
        countedUpiPaise = countedUpi.value,
        cashDifferencePaise = cashDifference,
        upiDifferencePaise = upiDifference,
        reason = reason,
    )

private fun DayTakings.toView(): DayTakingsView =
    DayTakingsView(
        cashInPaise = cashIn.value,
        cashOutPaise = cashOut.value,
        upiInPaise = upiIn.value,
        upiOutPaise = upiOut.value,
        expectedCashPaise = expectedCash,
        expectedUpiPaise = expectedUpi,
        billsCount = billsCount,
        billedPaise = billed.value,
        discountsPaise = discounts.value,
        duesPaise = dues.value,
        fromAdvancesPaise = fromAdvances.value,
        refundsCount = refundsCount,
    )

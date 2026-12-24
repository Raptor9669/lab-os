package com.labos.pricing.internal.web

import com.labos.catalog.OrderableTest
import com.labos.platform.Paise
import com.labos.platform.atUtc
import com.labos.pricing.PackageQuoteLine
import com.labos.pricing.Quote
import com.labos.pricing.RateCardClient
import com.labos.pricing.RateCardKind
import com.labos.pricing.internal.app.RateCardDetails
import com.labos.pricing.internal.domain.CardPrices
import com.labos.pricing.internal.domain.PackageRateItem
import com.labos.pricing.internal.domain.Price
import com.labos.pricing.internal.domain.RateCard
import com.labos.pricing.internal.domain.RateCardSettings
import com.labos.pricing.internal.domain.RateCardStatus
import com.labos.pricing.internal.domain.RateItem
import com.labos.pricing.internal.domain.UnlistedTests
import org.springframework.core.convert.converter.Converter
import org.springframework.stereotype.Component
import com.labos.pricing.internal.web.api.model.CollectionTiming as CollectionTimingView
import com.labos.pricing.internal.web.api.model.PackageRateItem as PackageRateItemView
import com.labos.pricing.internal.web.api.model.PackageTest as PackageTestView
import com.labos.pricing.internal.web.api.model.Price as PriceView
import com.labos.pricing.internal.web.api.model.Quote as QuoteView
import com.labos.pricing.internal.web.api.model.QuoteLine as QuoteLineView
import com.labos.pricing.internal.web.api.model.QuotePackageLine as QuotePackageLineView
import com.labos.pricing.internal.web.api.model.QuotedRateCard as QuotedRateCardView
import com.labos.pricing.internal.web.api.model.RateCard as RateCardView
import com.labos.pricing.internal.web.api.model.RateCardClient as RateCardClientView
import com.labos.pricing.internal.web.api.model.RateCardDetails as RateCardDetailsView
import com.labos.pricing.internal.web.api.model.RateCardKind as RateCardKindView
import com.labos.pricing.internal.web.api.model.RateCardStatus as RateCardStatusView
import com.labos.pricing.internal.web.api.model.RateCardSummary as RateCardSummaryView
import com.labos.pricing.internal.web.api.model.RateItem as RateItemView
import com.labos.pricing.internal.web.api.model.ScheduledPrice as ScheduledPriceView
import com.labos.pricing.internal.web.api.model.UnlistedTests as UnlistedTestsView

internal fun RateItem.toView(): RateItemView =
    RateItemView(
        testId = test.id.value,
        code = test.code,
        name = test.name,
        preparation = test.preparation,
        timing = test.timing?.let { CollectionTimingView(CollectionTimingView.Moment.forValue(it.moment.code), it.minutesAfter) },
        current = current?.toCurrentView(),
        next = next?.toScheduledView(),
    )

internal fun PackageRateItem.toView(): PackageRateItemView =
    PackageRateItemView(
        packageId = pkg.id.value,
        code = pkg.code,
        name = pkg.name,
        tests = pkg.tests.map { it.toPackageTestView() },
        current = current?.toCurrentView(),
        next = next?.toScheduledView(),
    )

internal fun CardPrices.toWalkInView(): RateCardView = RateCardView(items.map { it.toView() }, packages.map { it.toView() })

private fun OrderableTest.toPackageTestView(): PackageTestView = PackageTestView(id.value, code, name)

private fun Price.toScheduledView(): ScheduledPriceView =
    ScheduledPriceView(
        effectiveFrom = effectiveFrom.atUtc(),
        amountPaise = amount?.value,
    )

private fun PackageQuoteLine.toView(): QuotePackageLineView =
    QuotePackageLineView(
        packageId = pkg.id.value,
        code = pkg.code,
        name = pkg.name,
        amountPaise = amount.value,
        atWalkInRate = atWalkInRate,
        tests = pkg.tests.map { it.toPackageTestView() },
    )

/** A price in effect, which always has an amount: a withdrawal leaves the test with none. */
private fun Price.toCurrentView(): PriceView =
    PriceView(amountPaise = checkNotNull(amount) { "A price in effect has an amount" }.value, effectiveFrom = effectiveFrom.atUtc())

internal fun Quote.toView(): QuoteView =
    QuoteView(
        lines = lines.map { QuoteLineView(it.test.id.value, it.test.code, it.test.name, it.amount.value, it.atWalkInRate) },
        packages = packages.map { it.toView() },
        totalPaise = total.value,
        pricedAt = pricedAt.atUtc(),
        rateCard = card?.let { QuotedRateCardView(it.id.value, it.kind.toView(), it.name) },
    )

internal fun RateCard.toSummaryView(): RateCardSummaryView =
    RateCardSummaryView(
        id = id.value,
        kind = kind.toView(),
        name = name,
        status = RateCardStatusView.forValue(status.code),
        unlistedTests = UnlistedTestsView.forValue(unlisted.code),
        onCredit = onCredit,
        version = version,
        referenceLabel = referenceLabel,
        client = client?.toView(),
        creditLimitPaise = creditLimit?.value,
    )

private fun RateCardClient.toView(): RateCardClientView = RateCardClientView(legalName = legalName, address = address, gstin = gstin)

internal fun RateCardDetails.toView(): RateCardDetailsView =
    RateCardDetailsView(
        id = card.id.value,
        kind = card.kind.toView(),
        name = card.name,
        status = RateCardStatusView.forValue(card.status.code),
        unlistedTests = UnlistedTestsView.forValue(card.unlisted.code),
        onCredit = card.onCredit,
        version = card.version,
        items = prices.items.map { it.toView() },
        packages = prices.packages.map { it.toView() },
        referenceLabel = card.referenceLabel,
        client = card.client?.toView(),
        creditLimitPaise = card.creditLimit?.value,
    )

internal fun RateCardKind.toView(): RateCardKindView = RateCardKindView.forValue(code)

internal fun RateCardKindView.toKind(): RateCardKind = RateCardKind.fromCode(value)

internal fun RateCardStatusView.toStatus(): RateCardStatus = RateCardStatus.fromCode(value)

internal fun settings(
    name: String,
    referenceLabel: String?,
    unlisted: UnlistedTestsView,
    onCredit: Boolean?,
    client: RateCardClientView?,
    creditLimitPaise: Long?,
): RateCardSettings =
    RateCardSettings(
        name,
        referenceLabel,
        UnlistedTests.fromCode(unlisted.value),
        onCredit ?: false,
        client?.let { RateCardClient(it.legalName, it.address, it.gstin) },
        creditLimitPaise?.let(::Paise),
    )

/** Reads the card list's status filter as the contract writes it. */
@Component
internal class RateCardStatusConverter : Converter<String, RateCardStatusView> {
    override fun convert(source: String): RateCardStatusView = RateCardStatusView.forValue(source)
}

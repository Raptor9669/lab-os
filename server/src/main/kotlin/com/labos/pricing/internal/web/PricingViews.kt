package com.labos.pricing.internal.web

import com.labos.platform.atUtc
import com.labos.pricing.Quote
import com.labos.pricing.internal.domain.Price
import com.labos.pricing.internal.domain.RateItem
import com.labos.pricing.internal.web.api.model.Price as PriceView
import com.labos.pricing.internal.web.api.model.Quote as QuoteView
import com.labos.pricing.internal.web.api.model.QuoteLine as QuoteLineView
import com.labos.pricing.internal.web.api.model.RateItem as RateItemView

internal fun RateItem.toView(): RateItemView =
    RateItemView(testId = test.id.value, code = test.code, name = test.name, current = current?.toView(), next = next?.toView())

private fun Price.toView(): PriceView = PriceView(amountPaise = amount.value, effectiveFrom = effectiveFrom.atUtc())

internal fun Quote.toView(): QuoteView =
    QuoteView(
        lines = lines.map { QuoteLineView(it.test.id.value, it.test.code, it.test.name, it.amount.value) },
        totalPaise = total.value,
        pricedAt = pricedAt.atUtc(),
    )

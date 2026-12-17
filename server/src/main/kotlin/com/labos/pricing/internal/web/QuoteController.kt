package com.labos.pricing.internal.web

import com.labos.catalog.PackageId
import com.labos.catalog.TestId
import com.labos.platform.Purpose
import com.labos.platform.Requires
import com.labos.pricing.RateCardId
import com.labos.pricing.internal.PricingPermissions
import com.labos.pricing.internal.app.QuoteTests
import com.labos.pricing.internal.web.api.QuotesApi
import com.labos.pricing.internal.web.api.model.Quote
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

/** Quotes at the walk-in rate or on a rate card (contract: contracts/openapi/pricing/pricing.yaml, ADR-038, ADR-051). */
@RestController
internal class QuoteController(
    private val quoteTests: QuoteTests,
) : QuotesApi {
    @Requires(PricingPermissions.QUOTE, Purpose.BILLING)
    override fun getQuote(
        rateCardId: UUID?,
        testId: List<UUID>?,
        packageId: List<UUID>?,
    ): ResponseEntity<Quote> =
        ResponseEntity.ok(
            quoteTests
                .quote(testId.orEmpty().map(::TestId), packageId.orEmpty().map(::PackageId), rateCardId?.let(::RateCardId))
                .toView(),
        )
}

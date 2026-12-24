package com.labos.orders.internal.app

import com.labos.catalog.TestId
import com.labos.orders.AddedTest
import com.labos.orders.AddedTests
import com.labos.orders.OrderItemId
import com.labos.orders.VisitId
import com.labos.orders.events.OrderItemsAdded
import com.labos.orders.internal.db.VisitRepository
import com.labos.orders.internal.domain.EveryTestReported
import com.labos.orders.internal.domain.OrderItem
import com.labos.orders.internal.domain.OrderItemStatus
import com.labos.orders.internal.domain.TestAlreadyOrdered
import com.labos.orders.internal.domain.TestNotOrderable
import com.labos.orders.internal.domain.TestNotPriced
import com.labos.orders.internal.domain.VisitFull
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.Ids
import com.labos.platform.Purpose
import com.labos.platform.TenantContext
import com.labos.platform.nowMicros
import com.labos.pricing.Pricing
import com.labos.pricing.QuoteLine
import com.labos.pricing.QuoteProblem
import com.labos.pricing.QuoteResult
import com.labos.pricing.RateCardId
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/**
 * Adds a test to a visit that was made already (REQ-ORDR-019, ADR-112): a new line after the
 * visit's last, at the test's active version and its price now on the visit's own rate card, or at
 * the walk-in rate for a visit made on none.
 */
@Service
internal class AddTests(
    private val visits: VisitRepository,
    private val pricing: Pricing,
    private val auditLog: AuditLog,
    private val events: ApplicationEventPublisher,
    private val clock: Clock,
) : AddedTests {
    @Transactional(readOnly = true)
    override fun ordered(
        visit: VisitId,
        test: TestId,
    ): Boolean = visits.find(visit)?.items.orEmpty().any { it.testId == test }

    @Transactional(propagation = Propagation.MANDATORY)
    override fun add(
        visit: VisitId,
        test: TestId,
    ): AddedTest {
        val locked = checkNotNull(visits.lock(visit, items = true)) { "The visit a test is added to is the lab's" }
        if (locked.items.any { it.testId == test }) throw TestAlreadyOrdered()
        if (locked.items.size >= Pricing.MAX_TESTS) throw VisitFull()
        // A signed report changes only by an amendment, so a test added after it would reach nobody (ADR-073).
        if (locked.liveItems.all { it.status.signed }) throw EveryTestReported()
        val line = priced(test, locked.rateCard?.id)
        val now = clock.nowMicros()
        val item =
            OrderItem(
                id = OrderItemId(Ids.new()),
                line = locked.items.maxOf { it.line } + 1,
                testId = line.test.id,
                testVersionId = line.test.versionId,
                testCode = line.test.code,
                testName = line.test.name,
                amount = line.amount,
                status = OrderItemStatus.ORDERED,
            )
        visits.addItem(visit, item, now)
        auditLog.record(
            AuditEntry(
                "orders.visit.test-added",
                "orders.order-item",
                item.id.value,
                Purpose.CARE,
                mapOf("visitId" to visit.value, "testId" to test.value, "amountPaise" to line.amount.value),
            ),
        )
        events.publishEvent(OrderItemsAdded(Ids.new(), TenantContext.current(), now, visit, listOf(item.id)))
        return AddedTest(item.id, item.testVersionId)
    }

    private fun priced(
        test: TestId,
        card: RateCardId?,
    ): QuoteLine =
        when (val result = pricing.quote(listOf(test), card)) {
            is QuoteResult.Priced -> result.quote.lines.single()

            is QuoteResult.Refused -> throw if (QuoteProblem.NOT_PRICED in result.problems.values) TestNotPriced() else TestNotOrderable()

            // A card retired since the visit prices nothing any more.
            QuoteResult.CardUnavailable -> throw TestNotPriced()

            QuoteResult.TooManyTests -> error("One test is never too many")
        }
}

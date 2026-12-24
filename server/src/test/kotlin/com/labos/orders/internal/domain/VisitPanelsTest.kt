package com.labos.orders.internal.domain

import com.labos.catalog.OrderablePanel
import com.labos.catalog.OrderableTest
import com.labos.catalog.PanelId
import com.labos.catalog.TestId
import com.labos.catalog.TestVersionId
import com.labos.orders.OrderItemId
import com.labos.platform.Paise
import com.labos.testkit.Verifies
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import org.junit.jupiter.api.Test
import java.util.UUID

/** Which panels a visit's tests make (ADR-113). */
@Verifies("REQ-ORDR-020")
class VisitPanelsTest {
    private val a = TestId(UUID.randomUUID())
    private val b = TestId(UUID.randomUUID())
    private val c = TestId(UUID.randomUUID())
    private val d = TestId(UUID.randomUUID())

    @Test
    fun `panels are numbered in the order of their first tests, and leave the other tests alone`() {
        val (items, panels) = VisitPanels.group(ordered(listOf(d, b, c, a)), listOf(panel("AB", listOf(a, b)), panel("CD", listOf(c, d))))

        panels.map { it.line to it.code } shouldContainExactly listOf(1 to "CD", 2 to "AB")
        items.map { it.panelLine } shouldContainExactly listOf(1, 2, 1, 2)
        VisitPanels.group(ordered(listOf(a, b, c)), listOf(panel("AB", listOf(a, b)))).first.map { it.panelLine } shouldContainExactly
            listOf(1, 1, null)
    }

    @Test
    fun `a panel missing one of its tests isn't the visit's`() {
        val (items, panels) = VisitPanels.group(ordered(listOf(a, c)), listOf(panel("AB", listOf(a, b))))

        panels.shouldBeEmpty()
        items.map { it.panelLine } shouldContainExactly listOf(null, null)
    }

    @Test
    fun `a test two panels could take goes to the larger, then to the first by code`() {
        VisitPanels.group(ordered(listOf(a, b, c)), listOf(panel("AB", listOf(a, b)), panel("ABC", listOf(a, b, c)))).second.map {
            it.code
        } shouldContainExactly
            listOf("ABC")
        VisitPanels.group(ordered(listOf(a, b, c)), listOf(panel("Z", listOf(a, b)), panel("Y", listOf(b, c)))).second.map {
            it.code
        } shouldContainExactly
            listOf("Y")
    }

    private fun ordered(tests: List<TestId>): List<OrderItem> =
        tests.mapIndexed { index, test ->
            OrderItem(
                id = OrderItemId(UUID.randomUUID()),
                line = index + 1,
                testId = test,
                testVersionId = TestVersionId(UUID.randomUUID()),
                testCode = "T$index",
                testName = "Fixture test $index",
                amount = Paise(10_000),
                status = OrderItemStatus.ORDERED,
            )
        }

    private fun panel(
        code: String,
        tests: List<TestId>,
    ) = OrderablePanel(
        PanelId(UUID.randomUUID()),
        code,
        "Panel $code",
        tests.map { OrderableTest(it, "T", "Fixture test", TestVersionId(UUID.randomUUID()), versionNumber = 1) },
    )
}

package com.labos.orders.internal.domain

import com.labos.catalog.OrderablePanel
import com.labos.catalog.PanelId
import com.labos.catalog.TestId

/** A panel a visit has every test of, as it was then (ADR-113): the report heads those tests with its [name]. */
internal data class VisitPanel(
    val line: Int,
    val panelId: PanelId,
    val code: String,
    val name: String,
)

/** Which panels a visit's tests make (REQ-ORDR-020). */
internal object VisitPanels {
    /**
     * [items], each test of a panel pointing at it, and the panels, numbered in the order of their
     * first tests. A visit has a panel when it has every test of it, however they were ordered. A
     * test two panels could take goes to the one with more tests, then to the first by code.
     */
    fun group(
        items: List<OrderItem>,
        panels: List<OrderablePanel>,
    ): Pair<List<OrderItem>, List<VisitPanel>> {
        val free = items.map { it.testId }.toMutableSet()
        val panelOf = mutableMapOf<TestId, OrderablePanel>()
        panels.sortedWith(compareByDescending<OrderablePanel> { it.tests.size }.thenBy { it.code }).forEach { panel ->
            val tests = panel.tests.map { it.id }
            if (free.containsAll(tests)) {
                free -= tests.toSet()
                tests.forEach { panelOf[it] = panel }
            }
        }
        val made =
            items.mapNotNull { panelOf[it.testId] }.distinct().mapIndexed { index, panel ->
                VisitPanel(index + 1, panel.id, panel.code, panel.name)
            }
        val lines = made.associate { it.panelId to it.line }
        return items.map { item -> item.copy(panelLine = panelOf[item.testId]?.let { lines.getValue(it.id) }) } to made
    }
}

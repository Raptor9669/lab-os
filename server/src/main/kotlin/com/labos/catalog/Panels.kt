package com.labos.catalog

import java.util.UUID

/** A panel of the lab's tests, reported together under one heading (ADR-113). Never shared across labs. */
@JvmInline
value class PanelId(
    val value: UUID,
) {
    override fun toString(): String = value.toString()
}

/** A panel in use, every test of which the lab can order, in the panel's order. Its name is the report's heading. */
data class OrderablePanel(
    val id: PanelId,
    val code: String,
    val name: String,
    val tests: List<OrderableTest>,
)

/**
 * The current lab's panels, for the module that orders tests. It checks no permission: the use case
 * calling it has checked its own.
 */
interface Panels {
    /** Every panel the lab can order, by code. */
    fun orderable(): List<OrderablePanel>
}

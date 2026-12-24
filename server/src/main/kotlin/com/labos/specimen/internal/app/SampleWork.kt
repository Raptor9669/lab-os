package com.labos.specimen.internal.app

import com.labos.orders.OrderItemId
import com.labos.orders.VisitSummary
import com.labos.specimen.events.SpecimenAccepted

/** Of the tests a sample carries, those still to be done at this visit: a cancelled one is no longer anyone's work (ADR-100). */
internal fun VisitSummary.workOf(carried: List<OrderItemId>): List<SpecimenAccepted.Item> {
    val versions = items.associate { it.id to it.testVersionId }
    return carried.mapNotNull { item -> versions[item]?.let { SpecimenAccepted.Item(item, it) } }
}

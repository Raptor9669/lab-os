package com.labos.orders.internal.app

import com.labos.catalog.OrderablePanel
import com.labos.catalog.Panels
import com.labos.orders.internal.OrdersFeatures
import com.labos.orders.internal.OrdersPermissions
import com.labos.platform.Entitlements
import com.labos.platform.Policy
import com.labos.platform.Purpose
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** The panels the desk adds tests by (REQ-ORDR-020, ADR-113): the desk makes visits without seeing the catalogue. */
@Service
internal class FindPanels(
    private val entitlements: Entitlements,
    private val policy: Policy,
    private val panels: Panels,
) {
    @Transactional(readOnly = true)
    fun orderable(): List<OrderablePanel> {
        entitlements.require(OrdersFeatures.VISITS)
        policy.require(OrdersPermissions.CREATE_VISITS, Purpose.CARE)
        return panels.orderable()
    }
}

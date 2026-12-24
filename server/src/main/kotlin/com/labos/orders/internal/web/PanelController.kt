package com.labos.orders.internal.web

import com.labos.orders.internal.OrdersPermissions
import com.labos.orders.internal.app.FindPanels
import com.labos.orders.internal.web.api.PanelsApi
import com.labos.orders.internal.web.api.model.OrderablePanel
import com.labos.orders.internal.web.api.model.OrderablePanelList
import com.labos.orders.internal.web.api.model.OrderablePanelTest
import com.labos.platform.Purpose
import com.labos.platform.Requires
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.RestController

/** The panels a visit can have (contract: contracts/openapi/orders/orders.yaml, ADR-113). */
@RestController("ordersPanelController")
internal class PanelController(
    private val findPanels: FindPanels,
) : PanelsApi {
    @Requires(OrdersPermissions.CREATE_VISITS, Purpose.CARE)
    override fun listOrderablePanels(): ResponseEntity<OrderablePanelList> =
        ResponseEntity.ok(
            OrderablePanelList(
                findPanels.orderable().map { panel ->
                    OrderablePanel(
                        panelId = panel.id.value,
                        code = panel.code,
                        name = panel.name,
                        tests = panel.tests.map { OrderablePanelTest(testId = it.id.value, code = it.code) },
                    )
                },
            ),
        )
}

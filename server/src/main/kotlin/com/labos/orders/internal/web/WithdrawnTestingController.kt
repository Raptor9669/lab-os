package com.labos.orders.internal.web

import com.labos.orders.internal.OrdersPermissions
import com.labos.orders.internal.app.FindVisits
import com.labos.orders.internal.app.WithdrawnTesting
import com.labos.orders.internal.web.api.WithdrawnTestingApi
import com.labos.orders.internal.web.api.model.VisitList
import com.labos.platform.Purpose
import com.labos.platform.Requires
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.RestController

/** Visits whose patient withdrew their consent to testing (contract: contracts/openapi/orders/orders.yaml, ADR-133). */
@RestController
internal class WithdrawnTestingController(
    private val withdrawnTesting: WithdrawnTesting,
    private val findVisits: FindVisits,
) : WithdrawnTestingApi {
    @Requires(OrdersPermissions.CANCEL_TESTS, Purpose.CARE)
    override fun listWithdrawnTesting(): ResponseEntity<VisitList> =
        withdrawnTesting.waiting().map(findVisits::details).let { listed ->
            ResponseEntity.ok(VisitList(listed.items.map { it.toView() }, listed.more))
        }
}

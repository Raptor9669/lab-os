package com.labos.orders.internal.web

import com.labos.orders.VisitId
import com.labos.orders.internal.OrdersPermissions
import com.labos.orders.internal.app.BackEntryReviews
import com.labos.orders.internal.app.FindVisits
import com.labos.orders.internal.web.api.BackEntriesApi
import com.labos.orders.internal.web.api.model.BackEntryReview
import com.labos.orders.internal.web.api.model.Visit
import com.labos.orders.internal.web.api.model.VisitList
import com.labos.platform.Purpose
import com.labos.platform.Requires
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

/** The lab admin's review of visits back-entered after an outage (contract: contracts/openapi/orders/orders.yaml, ADR-092). */
@RestController
internal class BackEntryController(
    private val reviews: BackEntryReviews,
    private val findVisits: FindVisits,
) : BackEntriesApi {
    @Requires(OrdersPermissions.REVIEW_BACK_ENTRIES, Purpose.QUALITY)
    override fun listBackEntriesToReview(): ResponseEntity<VisitList> =
        reviews.awaiting().map(findVisits::details).let { listed ->
            ResponseEntity.ok(VisitList(listed.items.map { it.toView() }, listed.more))
        }

    @Requires(OrdersPermissions.REVIEW_BACK_ENTRIES, Purpose.QUALITY)
    override fun reviewBackEntry(
        visitId: UUID,
        backEntryReview: BackEntryReview,
    ): ResponseEntity<Visit> =
        ResponseEntity.ok(
            findVisits.details(listOf(reviews.review(VisitId(visitId), backEntryReview.note))).single().toView(),
        )
}

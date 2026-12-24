package com.labos.billing.internal.app

import com.labos.billing.internal.db.BillRepository
import com.labos.billing.internal.domain.BillStands
import com.labos.orders.VisitRepriceCheck
import com.labos.orders.VisitSummary
import org.springframework.stereotype.Component

/** A bill never changes, so one at a visit's old prices is cancelled to be billed again before they are corrected (ADR-139, ADR-153). */
@Component
internal class VisitsRepriced(
    private val bills: BillRepository,
) : VisitRepriceCheck {
    /** Holds the site's bills still, so none is made at the old prices meanwhile. */
    override fun check(visit: VisitSummary) {
        bills.lockSite(visit.siteId)
        if (bills.isBilled(visit.id)) throw BillStands()
    }
}

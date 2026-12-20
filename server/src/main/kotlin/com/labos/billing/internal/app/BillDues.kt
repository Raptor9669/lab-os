package com.labos.billing.internal.app

import com.labos.billing.BillStanding
import com.labos.billing.VisitDues
import com.labos.billing.internal.db.BillRepository
import com.labos.billing.internal.db.DueRepository
import com.labos.billing.internal.db.RefundRepository
import com.labos.orders.VisitId
import org.springframework.stereotype.Component

/** Billing's answer to how a visit's bill stands (ADR-072), from the bill, its cancellation and the dues it keeps. */
@Component
internal class BillDues(
    private val bills: BillRepository,
    private val refunds: RefundRepository,
    private val dues: DueRepository,
) : VisitDues {
    override fun standing(visit: VisitId): BillStanding {
        val bill = bills.ofVisit(visit) ?: return BillStanding.NotBilled
        if (refunds.cancelled(listOf(bill.id)).isNotEmpty()) return BillStanding.Cancelled
        return BillStanding.Billed(dues.dueOn(visit))
    }
}

package com.labos.billing.internal.app

import com.labos.billing.BillStanding
import com.labos.billing.VisitDues
import com.labos.billing.internal.db.BillRepository
import com.labos.billing.internal.db.DueRepository
import com.labos.billing.internal.db.RefundRepository
import com.labos.orders.VisitId
import com.labos.orders.Visits
import com.labos.pricing.Pricing
import org.springframework.stereotype.Component

/**
 * Billing's answer to how a visit stands (ADR-072), from its bills, their cancellations and the dues
 * they keep. A test added since the first bill is to be billed too (ADR-112), and a visit whose test
 * is on a cancelled bill isn't paid for. One on a rate card billed on credit waits for no money
 * (ADR-136).
 */
@Component
internal class BillDues(
    private val bills: BillRepository,
    private val refunds: RefundRepository,
    private val dues: DueRepository,
    private val visits: Visits,
    private val pricing: Pricing,
) : VisitDues {
    override fun standing(visit: VisitId): BillStanding {
        val visited = visits.find(visit)
        // A bill cancelled to be billed again counts as none: the visit waits for the one in its place (ADR-139).
        val issued =
            bills.ofVisit(visit).let { all ->
                refunds.toBillAgain(all.map { it.id }).let { again -> all.filter { it.id !in again } }
            }
        if (issued.isEmpty()) return BillStanding.NotBilled
        val (cancelled, standing) = refunds.cancelled(issued.map { it.id }).let { ids -> issued.partition { it.id in ids } }
        val tests =
            visited
                ?.items
                .orEmpty()
                .map { it.line }
                .toSet()
        return when {
            standing.isEmpty() || cancelled.any { bill -> bill.lines.any { it.line in tests } } -> BillStanding.Cancelled
            !standing.flatMap { it.lines }.map { it.line }.containsAll(tests) -> BillStanding.NotBilled
            visited?.rateCard?.let { pricing.card(it.id)?.onCredit } == true -> BillStanding.OnCredit
            else -> BillStanding.Billed(dues.dueOn(visit))
        }
    }
}

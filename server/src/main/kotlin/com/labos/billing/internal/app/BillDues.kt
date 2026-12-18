package com.labos.billing.internal.app

import com.labos.billing.VisitDues
import com.labos.billing.internal.db.DueRepository
import com.labos.orders.VisitId
import com.labos.platform.Paise
import org.springframework.stereotype.Component

/** Billing's answer to what is due on a visit (ADR-072), from the dues it keeps for each bill. */
@Component
internal class BillDues(
    private val dues: DueRepository,
) : VisitDues {
    override fun dueOn(visit: VisitId): Paise = dues.dueOn(visit)
}

package com.labos.orders.internal.app

import com.labos.orders.OrderItemId
import com.labos.orders.OrderItems
import com.labos.orders.internal.db.VisitRepository
import com.labos.orders.internal.domain.OrderItemStatus
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional

/** Moves order items on for the modules downstream, in the transaction of the step that moves them. */
@Service
internal class OrderItemProgress(
    private val visits: VisitRepository,
) : OrderItems {
    @Transactional(propagation = Propagation.MANDATORY)
    override fun startProcessing(items: Collection<OrderItemId>) {
        if (items.isNotEmpty()) visits.moveItems(items, OrderItemStatus.ORDERED, OrderItemStatus.IN_PROCESS)
    }
}

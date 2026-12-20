package com.labos.orders.internal.app

import com.labos.orders.OrderItemId
import com.labos.orders.OrderItems
import com.labos.orders.VisitId
import com.labos.orders.internal.db.VisitRepository
import com.labos.orders.internal.domain.OrderItemMove
import com.labos.orders.internal.domain.TestsPastBench
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional

/** Moves order items on for the modules downstream, in the transaction of the step that moves them. */
@Service
internal class OrderItemProgress(
    private val visits: VisitRepository,
    private val cancelTests: CancelTests,
) : OrderItems {
    @Transactional(propagation = Propagation.MANDATORY)
    override fun startProcessing(items: Collection<OrderItemId>) = visits.moveItems(items, OrderItemMove.START)

    @Transactional(propagation = Propagation.MANDATORY)
    override fun resulted(items: Collection<OrderItemId>) = visits.moveItems(items, OrderItemMove.RESULT)

    @Transactional(propagation = Propagation.MANDATORY)
    override fun technicallyValidated(items: Collection<OrderItemId>) = visits.moveItems(items, OrderItemMove.VALIDATE)

    @Transactional(propagation = Propagation.MANDATORY)
    override fun reopened(items: Collection<OrderItemId>) = visits.moveItems(items, OrderItemMove.REOPEN)

    @Transactional(propagation = Propagation.MANDATORY)
    override fun authorised(items: Collection<OrderItemId>) = visits.moveItems(items, OrderItemMove.AUTHORISE)

    @Transactional(propagation = Propagation.MANDATORY)
    override fun released(visit: VisitId) = visits.moveItemsOf(visit, OrderItemMove.RELEASE)

    @Transactional(propagation = Propagation.MANDATORY)
    override fun awaitRecollection(items: Collection<OrderItemId>) {
        if (visits.lockItemStatuses(items).values.any { !it.atBench }) throw TestsPastBench()
        visits.moveItems(items, OrderItemMove.RECOLLECT)
    }

    @Transactional(propagation = Propagation.MANDATORY)
    override fun delivered(visit: VisitId) = visits.moveItemsOf(visit, OrderItemMove.DELIVER)

    @Transactional(propagation = Propagation.MANDATORY)
    override fun cancelUnreported(
        visit: VisitId,
        reason: String,
    ) = cancelTests.cancelUnreported(visit, reason)
}

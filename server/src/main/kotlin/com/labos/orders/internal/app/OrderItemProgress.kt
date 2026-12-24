package com.labos.orders.internal.app

import com.labos.orders.OrderItemId
import com.labos.orders.OrderItems
import com.labos.orders.VisitId
import com.labos.orders.internal.db.OrderItemRepository
import com.labos.orders.internal.domain.OrderItemMove
import com.labos.orders.internal.domain.TestsPastBench
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional

/** Moves order items on for the modules downstream, in the transaction of the step that moves them. */
@Service
internal class OrderItemProgress(
    private val orderItems: OrderItemRepository,
    private val cancelTests: CancelTests,
) : OrderItems {
    @Transactional(propagation = Propagation.MANDATORY)
    override fun startProcessing(items: Collection<OrderItemId>) = orderItems.move(items, OrderItemMove.START)

    @Transactional(propagation = Propagation.MANDATORY)
    override fun resulted(items: Collection<OrderItemId>) = orderItems.move(items, OrderItemMove.RESULT)

    @Transactional(propagation = Propagation.MANDATORY)
    override fun valuesWithdrawn(items: Collection<OrderItemId>) = orderItems.move(items, OrderItemMove.UNRESULT)

    @Transactional(propagation = Propagation.MANDATORY)
    override fun technicallyValidated(items: Collection<OrderItemId>) = orderItems.move(items, OrderItemMove.VALIDATE)

    @Transactional(propagation = Propagation.MANDATORY)
    override fun reopened(items: Collection<OrderItemId>) = orderItems.move(items, OrderItemMove.REOPEN)

    @Transactional(propagation = Propagation.MANDATORY)
    override fun authorised(items: Collection<OrderItemId>) = orderItems.move(items, OrderItemMove.AUTHORISE)

    @Transactional(propagation = Propagation.MANDATORY)
    override fun unsigned(visit: VisitId) = orderItems.unsign(visit)

    @Transactional(propagation = Propagation.MANDATORY)
    override fun withdraw(
        visit: VisitId,
        items: Collection<OrderItemId>,
        reason: String,
    ) = cancelTests.withdraw(visit, items, reason)

    @Transactional(propagation = Propagation.MANDATORY)
    override fun released(visit: VisitId) = orderItems.moveOf(visit, OrderItemMove.RELEASE)

    @Transactional(propagation = Propagation.MANDATORY)
    override fun awaitRecollection(items: Collection<OrderItemId>) {
        if (orderItems.lockStatuses(items).values.any { !it.atBench }) throw TestsPastBench()
        orderItems.move(items, OrderItemMove.RECOLLECT)
    }

    @Transactional(propagation = Propagation.MANDATORY)
    override fun delivered(visit: VisitId) = orderItems.moveOf(visit, OrderItemMove.DELIVER)

    @Transactional(propagation = Propagation.MANDATORY)
    override fun cancelUnreported(
        visit: VisitId,
        reason: String,
        except: Set<Int>,
    ) = cancelTests.cancelUnreported(visit, reason, except)
}

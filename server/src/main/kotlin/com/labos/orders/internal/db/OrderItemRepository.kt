package com.labos.orders.internal.db

import com.labos.orders.OrderItemId
import com.labos.orders.VisitId
import com.labos.orders.internal.db.jooq.Tables.ITEM_CANCELLATION
import com.labos.orders.internal.db.jooq.Tables.ORDER_ITEM
import com.labos.orders.internal.domain.ItemCancellation
import com.labos.orders.internal.domain.OrderItemMove
import com.labos.orders.internal.domain.OrderItemStatus
import com.labos.platform.TenantContext
import com.labos.platform.atUtc
import org.jooq.Condition
import org.jooq.DSLContext
import org.springframework.stereotype.Repository

/** The tests of the lab's visits as they move on: each one's status, and why one was cancelled (ADR-098, ADR-100). */
@Repository
internal class OrderItemRepository(
    private val dsl: DSLContext,
) {
    /** Makes [move] with those of [items] it applies to. */
    fun move(
        items: Collection<OrderItemId>,
        move: OrderItemMove,
    ) {
        if (items.isEmpty()) return
        moveWhere(move, ORDER_ITEM.ID.`in`(items.map { it.value }))
    }

    /** Makes [move] with those of [visit]'s items it applies to. */
    fun moveOf(
        visit: VisitId,
        move: OrderItemMove,
    ) {
        moveWhere(move, ORDER_ITEM.VISIT_ID.eq(visit.value))
    }

    /** Takes [visit]'s tests off its voided report (ADR-141): nothing signed carries any of them, those back at the bench too. */
    fun unsign(visit: VisitId) {
        moveOf(visit, OrderItemMove.UNSIGN)
        dsl
            .update(ORDER_ITEM)
            .set(ORDER_ITEM.REPORTED, false)
            .where(ORDER_ITEM.VISIT_ID.eq(visit.value), ORDER_ITEM.REPORTED.isTrue)
            .execute()
    }

    private fun moveWhere(
        move: OrderItemMove,
        items: Condition,
    ) {
        val update = dsl.update(ORDER_ITEM).set(ORDER_ITEM.STATUS, move.to.code)
        // A test a signed report has carried stays so, whatever comes after (ADR-100).
        if (move == OrderItemMove.AUTHORISE) update.set(ORDER_ITEM.REPORTED, true)
        update.where(items, ORDER_ITEM.STATUS.`in`(move.from.map { it.code })).execute()
    }

    /**
     * Cancels the tests [cancellations] name, each kept with its reason (ADR-100). The caller holds
     * the visit's lock and has read each test's status under it.
     */
    fun cancel(cancellations: List<ItemCancellation>) {
        if (cancellations.isEmpty()) return
        cancellations.forEach { cancellation ->
            dsl
                .insertInto(ITEM_CANCELLATION)
                .set(ITEM_CANCELLATION.ORDER_ITEM_ID, cancellation.orderItemId.value)
                .set(ITEM_CANCELLATION.TENANT_ID, TenantContext.current().value)
                .set(ITEM_CANCELLATION.VISIT_ID, cancellation.visitId.value)
                .set(ITEM_CANCELLATION.PREVIOUS_STATUS, cancellation.previousStatus.code)
                .set(ITEM_CANCELLATION.REASON, cancellation.reason)
                .set(ITEM_CANCELLATION.CANCELLED_BY, cancellation.cancelledBy.value)
                .set(ITEM_CANCELLATION.CANCELLED_AT, cancellation.cancelledAt.atUtc())
                .set(ITEM_CANCELLATION.WITHDRAWN, cancellation.withdrawn)
                .execute()
        }
        cancellations.groupBy({ it.move }) { it.orderItemId }.forEach { (step, items) -> move(items, step) }
    }

    /** Holds [items] still until the transaction ends, and says the visit of each the lab has. */
    fun lock(items: Collection<OrderItemId>): Map<OrderItemId, VisitId> =
        if (items.isEmpty()) {
            emptyMap()
        } else {
            dsl
                .select(ORDER_ITEM.ID, ORDER_ITEM.VISIT_ID)
                .from(ORDER_ITEM)
                .where(ORDER_ITEM.ID.`in`(items.map { it.value }))
                .orderBy(ORDER_ITEM.ID)
                .forUpdate()
                .fetch()
                .associate { OrderItemId(it.value1()) to VisitId(it.value2()) }
        }

    /** Holds [items] still until the transaction ends, and says the status of each the lab has. */
    fun lockStatuses(items: Collection<OrderItemId>): Map<OrderItemId, OrderItemStatus> =
        if (items.isEmpty()) {
            emptyMap()
        } else {
            dsl
                .select(ORDER_ITEM.ID, ORDER_ITEM.STATUS)
                .from(ORDER_ITEM)
                .where(ORDER_ITEM.ID.`in`(items.map { it.value }))
                .orderBy(ORDER_ITEM.ID)
                .forUpdate()
                .fetch()
                .associate { OrderItemId(it.value1()) to OrderItemStatus.fromCode(it.value2()) }
        }
}

package com.labos.orders.internal.app

import com.labos.orders.OrderItemId
import com.labos.orders.VisitId
import com.labos.orders.events.OrderItemsCancelled
import com.labos.orders.internal.OrdersFeatures
import com.labos.orders.internal.OrdersPermissions
import com.labos.orders.internal.db.OrderItemRepository
import com.labos.orders.internal.db.VisitRepository
import com.labos.orders.internal.domain.InvalidCancellation
import com.labos.orders.internal.domain.ItemCancellation
import com.labos.orders.internal.domain.OrderItem
import com.labos.orders.internal.domain.TestNotCancellable
import com.labos.orders.internal.domain.Visit
import com.labos.platform.ActorContext
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.Entitlements
import com.labos.platform.FieldError
import com.labos.platform.Ids
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import com.labos.platform.TenantContext
import com.labos.platform.nowMicros
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/**
 * Cancelling a visit's tests (ADR-100): the desk or the lab admin names the tests and why. A test
 * with all its values needs approval, which holding [OrdersPermissions.CANCEL_RESULTED_TESTS] is;
 * one a signed report carries is refused, because a signed report changes only by an amendment.
 * The other modules hear of it once, and from then on see the visit without the test.
 */
@Service
internal class CancelTests(
    private val entitlements: Entitlements,
    private val policy: Policy,
    private val visits: VisitRepository,
    private val orderItems: OrderItemRepository,
    private val auditLog: AuditLog,
    private val events: ApplicationEventPublisher,
    private val clock: Clock,
) {
    /** Cancels [items] of visit [id], for [reason]. */
    @Transactional
    fun cancel(
        id: VisitId,
        items: List<OrderItemId>,
        reason: String,
    ) {
        entitlements.require(OrdersFeatures.VISITS)
        policy.require(OrdersPermissions.CANCEL_TESTS, Purpose.CARE)
        val visit =
            visits.lock(id, items = true)?.takeIf { policy.allows(OrdersPermissions.CANCEL_TESTS, it.siteId) }
                ?: throw ResourceNotFound("visit")
        val cleaned = reason.trim()
        val named = visit.items.filter { it.id in items }
        val errors =
            buildList {
                when {
                    cleaned.isEmpty() -> add(FieldError(REASON, "Required"))
                    cleaned.length > ItemCancellation.MAX_REASON -> add(FieldError(REASON, "Size"))
                }
                when {
                    items.isEmpty() -> add(FieldError(ITEMS, "Required"))
                    items.size != items.toSet().size -> add(FieldError(ITEMS, "Duplicate"))
                    named.size != items.size -> add(FieldError(ITEMS, "Unknown"))
                }
            }
        if (errors.isNotEmpty()) throw InvalidCancellation(errors)
        if (named.any { !it.cancellable }) throw TestNotCancellable()
        if (named.any { it.status.resulted }) policy.require(OrdersPermissions.CANCEL_RESULTED_TESTS, Purpose.CARE)

        cancel(visit, named, cleaned)
    }

    /**
     * Cancels every test of [visit] no signed report carries, for [reason], as its bill is
     * cancelled (ADR-055): the refund's approval is the approval. Those on the lines [except] stay,
     * as another bill charges them. Inside the refund's transaction.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    fun cancelUnreported(
        visit: VisitId,
        reason: String,
        except: Set<Int>,
    ) {
        val locked = checkNotNull(visits.lock(visit, items = true)) { "A bill's visit is the lab's" }
        cancel(locked, locked.items.filter { it.cancellable && it.line !in except }, reason.trim().take(ItemCancellation.MAX_REASON))
    }

    /**
     * Cancels [items] of [visit], which a signed report carried, as its amendment withdraws them
     * (ADR-141). Inside the amendment's transaction.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    fun withdraw(
        visit: VisitId,
        items: Collection<OrderItemId>,
        reason: String,
    ) {
        val locked = checkNotNull(visits.lock(visit, items = true)) { "A report's visit is the lab's" }
        cancel(locked, locked.items.filter { it.id in items && !it.cancelled }, reason, withdrawn = true)
    }

    private fun cancel(
        visit: Visit,
        items: List<OrderItem>,
        reason: String,
        withdrawn: Boolean = false,
    ) {
        if (items.isEmpty()) return
        val now = clock.nowMicros()
        val by = checkNotNull(ActorContext.current().userId) { "Staff cancel tests" }
        orderItems.cancel(items.map { ItemCancellation(it.id, visit.id, it.status, reason, by, now, withdrawn) })
        items.forEach { item ->
            auditLog.record(
                AuditEntry(
                    "orders.visit.test-cancelled",
                    "orders.order-item",
                    item.id.value,
                    Purpose.CARE,
                    // The reason stays with the cancellation: the trail holds IDs.
                    mapOf("visitId" to visit.id.value, "previousStatus" to item.status, "withdrawn" to withdrawn),
                ),
            )
        }
        events.publishEvent(OrderItemsCancelled(Ids.new(), TenantContext.current(), now, visit.id, items.map { it.id }))
    }

    private companion object {
        const val REASON = "reason"
        const val ITEMS = "orderItemIds"
    }
}

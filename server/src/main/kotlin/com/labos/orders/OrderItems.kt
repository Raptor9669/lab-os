package com.labos.orders

/**
 * Moves the current lab's order items on (implementation guide §22.11). The modules downstream of
 * orders call it inside their own transaction, because orders listens to none of their events.
 * It checks no permission of its own: the use case calling it has checked its own.
 */
interface OrderItems {
    /** Moves those of [items] still ordered to in process, as the sample carrying them is accepted (ADR-041). */
    fun startProcessing(items: Collection<OrderItemId>)
}

package com.labos.orders

/**
 * Moves the current lab's order items on (implementation guide §22.11, ADR-098). The modules
 * downstream of orders call it inside their own transaction, because orders listens to none of
 * their events. It checks no permission of its own: the use case calling it has checked its own.
 *
 * Each move takes the items it applies to and leaves the rest where they are: an item already
 * further on, cancelled, or still out at a reference lab doesn't move. So a step heard twice
 * changes nothing.
 */
interface OrderItems {
    /** Moves those of [items] still ordered to in process, as the sample carrying them is accepted (ADR-041). */
    fun startProcessing(items: Collection<OrderItemId>)

    /**
     * Moves [items] back to ordered, as the accepted sample carrying them is rejected and they wait
     * for the recollected one (ADR-102). Refused with ORDERS_TESTS_PAST_BENCH, and nothing moves,
     * when one is sent out, validated or on a signed report.
     */
    fun awaitRecollection(items: Collection<OrderItemId>)

    /** Moves [items] to resulted, as every parameter of their tests has a value. */
    fun resulted(items: Collection<OrderItemId>)

    /** Moves [items] back to in process, as the values of their tests are withdrawn (ADR-144). */
    fun valuesWithdrawn(items: Collection<OrderItemId>)

    /** Moves [items] to technically validated, as a technologist validates their tests. */
    fun technicallyValidated(items: Collection<OrderItemId>)

    /** Moves [items] back to resulted, as their tests go back to the bench for an amendment (ADR-073). */
    fun reopened(items: Collection<OrderItemId>)

    /** Moves [items] to authorised, as a signatory signs a report version that carries their tests. */
    fun authorised(items: Collection<OrderItemId>)

    /**
     * Moves [visit]'s signed items back to technically validated, as its signed report is voided
     * (ADR-141): they may be cancelled again.
     */
    fun unsigned(visit: VisitId)

    /**
     * Cancels [items] of [visit], which its signed report carried, for [reason], as an amendment
     * withdraws them (ADR-141): the signatory amending is the approval. The next version prints
     * that they were withdrawn, and why.
     */
    fun withdraw(
        visit: VisitId,
        items: Collection<OrderItemId>,
        reason: String,
    )

    /** Moves [visit]'s authorised items to released, as its signed report goes out: queued for delivery, or printed. */
    fun released(visit: VisitId)

    /** Moves [visit]'s authorised and released items to delivered, as a delivery of its signed report is sent. */
    fun delivered(visit: VisitId)

    /**
     * Cancels every test of [visit] no signed report carries, for [reason], as the visit's bill is
     * cancelled (ADR-055, ADR-100): the visit is called off, and the refund's approval is the approval.
     * The tests on the lines [except] stay: another bill of the visit charges them (ADR-112).
     */
    fun cancelUnreported(
        visit: VisitId,
        reason: String,
        except: Set<Int> = emptySet(),
    )
}

package com.labos.orders.internal.domain

import com.labos.testkit.Verifies
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

internal class OrderItemMoveTest {
    /** [status] after [moves], each made only from a status it leads from, as the one UPDATE does. */
    private fun after(
        status: OrderItemStatus,
        vararg moves: OrderItemMove,
    ): OrderItemStatus = moves.fold(status) { at, move -> if (at in move.from) move.to else at }

    @Test
    @Verifies("REQ-ORDR-014")
    fun `a sent-out test whose values are typed before its report's receipt moves on, and the late receipt doesn't move it back`() {
        after(OrderItemStatus.SENT_OUT, OrderItemMove.RESULT, OrderItemMove.VALIDATE) shouldBe OrderItemStatus.TECHNICALLY_VALIDATED
        after(
            OrderItemStatus.SENT_OUT,
            OrderItemMove.RESULT,
            OrderItemMove.VALIDATE,
            OrderItemMove.AUTHORISE,
            OrderItemMove.RELEASE,
            OrderItemMove.DELIVER,
            OrderItemMove.RECEIVE_RESULT,
        ) shouldBe OrderItemStatus.DELIVERED
        after(OrderItemStatus.SENT_OUT, OrderItemMove.RECEIVE_RESULT, OrderItemMove.RESULT) shouldBe OrderItemStatus.RESULTED
    }

    @Test
    @Verifies("REQ-ORDR-014")
    fun `no move leads from a cancelled test, a step heard twice changes nothing, and a reopening leads back from a delivered one`() {
        OrderItemMove.entries.forEach { it.from shouldNotContain OrderItemStatus.CANCELLED }
        OrderItemMove.entries.forEach { it.from shouldNotContain it.to }
        OrderItemMove.REOPEN.from shouldContain OrderItemStatus.DELIVERED
    }
}

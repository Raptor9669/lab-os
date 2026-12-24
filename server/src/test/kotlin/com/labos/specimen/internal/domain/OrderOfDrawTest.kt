package com.labos.specimen.internal.domain

import com.labos.catalog.CollectionMoment
import com.labos.catalog.CollectionTiming
import com.labos.catalog.Tube
import com.labos.orders.OrderItemId
import com.labos.testkit.Verifies
import io.kotest.matchers.collections.shouldContainExactly
import org.junit.jupiter.api.Test
import java.util.UUID

/** How a visit's tests go into tubes, at each time a sample is taken (ADR-041, ADR-130). */
internal class OrderOfDrawTest {
    @Test
    @Verifies("REQ-SPEC-020")
    fun `tests at different timings never share a tube, and one at any time goes with the first draw`() {
        val fasting = test(Tube.FLUORIDE, FASTING)
        val lipids = test(Tube.SERUM, FASTING)
        val afterMeal = test(Tube.FLUORIDE, afterMeal(120))
        val liver = test(Tube.SERUM)
        val count = test(Tube.EDTA)

        plan(afterMeal, count, liver, fasting, lipids) shouldContainExactly
            listOf(
                OrderOfDraw.PlannedTube(Tube.SERUM, listOf(liver.item, lipids.item), FASTING),
                OrderOfDraw.PlannedTube(Tube.EDTA, listOf(count.item)),
                OrderOfDraw.PlannedTube(Tube.FLUORIDE, listOf(fasting.item), FASTING),
                OrderOfDraw.PlannedTube(Tube.FLUORIDE, listOf(afterMeal.item), afterMeal(120)),
            )
    }

    @Test
    @Verifies("REQ-SPEC-020")
    fun `the draws come in the order they are taken, by how long after the meal or the dose`() {
        val second = test(Tube.FLUORIDE, afterDose(120))
        val first = test(Tube.FLUORIDE, afterDose(60))
        val urine = test(Tube.URINE, afterDose(60))
        val before = test(Tube.FLUORIDE, FASTING)

        plan(second, urine, first, before).map { it.tube to it.timing } shouldContainExactly
            listOf(
                Tube.FLUORIDE to FASTING,
                Tube.FLUORIDE to afterDose(60),
                Tube.URINE to afterDose(60),
                Tube.FLUORIDE to afterDose(120),
            )
    }

    @Test
    @Verifies("REQ-SPEC-020", "REQ-SPEC-002")
    fun `a container that isn't a tube holds one test, whatever its timing`() {
        val timed = test(Tube.OTHER, afterMeal(60))
        val anyTime = test(Tube.OTHER)

        plan(timed, anyTime) shouldContainExactly
            listOf(
                OrderOfDraw.PlannedTube(Tube.OTHER, listOf(timed.item), afterMeal(60)),
                OrderOfDraw.PlannedTube(Tube.OTHER, listOf(anyTime.item)),
            )
    }

    private fun plan(vararg tests: OrderOfDraw.ToCollect) = OrderOfDraw.plan(tests.toList())

    private fun test(
        tube: Tube,
        timing: CollectionTiming? = null,
    ) = OrderOfDraw.ToCollect(OrderItemId(UUID.randomUUID()), tube, timing)

    private fun afterMeal(minutes: Int) = CollectionTiming(CollectionMoment.AFTER_MEAL, minutes)

    private fun afterDose(minutes: Int) = CollectionTiming(CollectionMoment.AFTER_DOSE, minutes)

    private companion object {
        val FASTING = CollectionTiming(CollectionMoment.FASTING)
    }
}

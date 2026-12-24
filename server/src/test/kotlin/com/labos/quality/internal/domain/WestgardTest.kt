package com.labos.quality.internal.domain

import com.labos.testkit.Verifies
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.checkAll
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.util.UUID

/**
 * The Westgard rules (REQ-QUAL-003), as Westgard, Barry, Hunt and Groth define them (Clin Chem
 * 1981;27:493–501). Values are in SDs from a mean of 100 with an SD of 2, so 4.0 SD is 108.
 */
@Verifies("REQ-QUAL-003")
internal class WestgardTest {
    private val low = UUID.fromString("00000000-0000-7000-8000-000000000001")
    private val high = UUID.fromString("00000000-0000-7000-8000-000000000002")

    @Test
    fun `a value more than 2 SD away warns, and one more than 3 SD away rejects, while one exactly on a limit passes`() {
        check(run(low to "2.0")) shouldBe listOf(emptySet())
        check(run(low to "2.001")) shouldBe listOf(setOf(QcRule.ONE_2S))
        check(run(low to "-3.0")) shouldBe listOf(setOf(QcRule.ONE_2S))
        check(run(low to "-3.001")) shouldBe listOf(setOf(QcRule.ONE_2S, QcRule.ONE_3S))
    }

    @Test
    fun `2-2s fails two materials beyond 2 SD on one side in a run, or a material's value and its last`() {
        check(run(low to "2.5", high to "2.1")) shouldBe List(2) { setOf(QcRule.ONE_2S, QcRule.TWO_2S) }
        check(run(low to "2.5", high to "-2.1")).map { QcRule.TWO_2S in it } shouldBe listOf(false, false)
        check(run(low to "-2.4"), before = run(low to "-2.2", high to "0.5")) shouldBe listOf(setOf(QcRule.ONE_2S, QcRule.TWO_2S))
        check(run(low to "-2.4"), before = run(low to "2.2")) shouldBe listOf(setOf(QcRule.ONE_2S))
        // Its last value is the material's, not another material's in between.
        check(run(low to "2.4"), before = run(low to "2.2") + run(high to "0.1")) shouldBe listOf(setOf(QcRule.ONE_2S, QcRule.TWO_2S))
    }

    @Test
    fun `R-4s fails a run with one material beyond 2 SD above the mean and another beyond 2 SD below`() {
        check(run(low to "2.1", high to "-2.2")) shouldBe List(2) { setOf(QcRule.ONE_2S, QcRule.R_4S) }
        check(run(low to "2.1", high to "-1.9")) shouldBe listOf(setOf(QcRule.ONE_2S), emptySet())
        // Across runs it is not R-4s.
        check(run(low to "-2.2"), before = run(low to "2.1")) shouldBe listOf(setOf(QcRule.ONE_2S))
    }

    @Test
    @Verifies("REQ-QUAL-013")
    fun `2-2s and R-4s look at the levels run together but sent apart, and only the run's own value fails`() {
        val point = { value: String -> run(low to value) }
        Westgard.check(run(high to "2.1"), emptyList(), QcRule.REJECTION, point("2.5")) shouldBe
            listOf(setOf(QcRule.ONE_2S, QcRule.TWO_2S))
        Westgard.check(run(high to "2.1"), emptyList(), QcRule.REJECTION, point("-2.5")) shouldBe
            listOf(setOf(QcRule.ONE_2S, QcRule.R_4S))
        Westgard.check(run(high to "1.9"), emptyList(), QcRule.REJECTION, point("2.5")) shouldBe listOf(emptySet())
    }

    @Test
    fun `4-1s fails four values in a row beyond 1 SD on one side, within a material or across materials`() {
        val material = run(low to "1.2") + run(low to "1.5") + run(low to "1.1")
        check(run(low to "1.3"), before = material) shouldBe listOf(setOf(QcRule.FOUR_1S))
        check(run(low to "1.0"), before = material) shouldBe listOf(emptySet())
        check(run(low to "1.2", high to "1.4"), before = run(low to "1.1", high to "1.6")) shouldBe List(2) { setOf(QcRule.FOUR_1S) }
        check(run(low to "1.2", high to "1.4"), before = run(low to "1.1", high to "-1.6")).map { QcRule.FOUR_1S in it } shouldBe
            listOf(false, false)
    }

    @Test
    fun `10x fails ten values in a row on one side of the mean, and a value on the mean breaks the row`() {
        val nine = (1..9).flatMap { run(low to "-0.${it % 9 + 1}") }
        check(run(low to "-0.2"), before = nine) shouldBe listOf(setOf(QcRule.TEN_X))
        check(run(low to "0.2"), before = nine) shouldBe listOf(emptySet())
        check(run(low to "-0.2"), before = nine.drop(1) + run(low to "0")).single() shouldBe emptySet()
        val acrossMaterials = (1..4).flatMap { run(low to "0.4", high to "0.6") } + run(low to "0.3")
        check(run(high to "0.5"), before = acrossMaterials) shouldBe listOf(setOf(QcRule.TEN_X))
    }

    @Test
    fun `only the rejection rules the test uses reject, and 1-2s always warns`() {
        val rules = setOf(QcRule.ONE_3S)
        check(run(low to "2.5", high to "2.1"), rules = rules) shouldBe List(2) { setOf(QcRule.ONE_2S) }
        check(run(low to "3.5"), rules = rules) shouldBe listOf(setOf(QcRule.ONE_2S, QcRule.ONE_3S))
        RunStatus.of(setOf(QcRule.ONE_2S)) shouldBe RunStatus.WARNING
        RunStatus.of(setOf(QcRule.ONE_2S, QcRule.TWO_2S)) shouldBe RunStatus.REJECTED
        RunStatus.of(emptySet()) shouldBe RunStatus.ACCEPTED
    }

    @Test
    fun `a value within 1 SD of the mean, after up to three others within 1 SD, fails no rule`() {
        runBlocking {
            checkAll(Arb.int(-1000..1000), Arb.list(Arb.int(-1000..1000), 0..3)) { now, earlier ->
                val before = earlier.mapIndexed { index, thousandths -> point(if (index % 2 == 0) low else high, thousandths) }
                check(listOf(point(low, now)), before = before).single().shouldBeEmpty()
            }
        }
    }

    @Test
    fun `the rules see a value below the mean as they see its mirror above`() {
        runBlocking {
            checkAll(Arb.list(Arb.int(-4000..4000), 1..2), Arb.list(Arb.int(-4000..4000), 0..12)) { now, earlier ->
                val run = now.mapIndexed { index, value -> point(if (index == 0) low else high, value) }
                val before = earlier.mapIndexed { index, value -> point(if (index % 2 == 0) low else high, value) }
                check(run.map(::mirror), before = before.map(::mirror)) shouldBe check(run, before = before)
            }
        }
    }

    private fun check(
        run: List<QcPoint>,
        before: List<QcPoint> = emptyList(),
        rules: Set<QcRule> = QcRule.REJECTION,
    ): List<Set<QcRule>> = Westgard.check(run, before, rules)

    /** One run: a value of each material, given in SDs from the mean. */
    private fun run(vararg values: Pair<UUID, String>): List<QcPoint> =
        values.map { (material, sds) -> QcPoint(material, if (material == low) 1 else 2, deviation(BigDecimal(sds))) }

    /** A value [thousandths] of an SD from the mean, a thousandth for each unit; within 1 SD for ±1000. */
    private fun point(
        material: UUID,
        thousandths: Int,
    ): QcPoint = QcPoint(material, if (material == low) 1 else 2, deviation(BigDecimal(thousandths).movePointLeft(3)))

    private fun mirror(point: QcPoint): QcPoint =
        point.copy(deviation = Deviation(MEAN.subtract(point.deviation.value.subtract(MEAN)), MEAN, SD))

    private fun deviation(sds: BigDecimal): Deviation = Deviation(MEAN.add(sds.multiply(SD)), MEAN, SD)

    private companion object {
        val MEAN = BigDecimal("100")
        val SD = BigDecimal("2")
    }
}

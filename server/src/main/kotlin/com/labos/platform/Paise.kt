package com.labos.platform

/**
 * An amount of money in whole paise (implementation guide §5.3): ₹450 is `Paise(45_000)`. Money is
 * never a `Double`, and adding or subtracting overflows loudly rather than wrapping.
 */
@JvmInline
value class Paise(
    val value: Long,
) : Comparable<Paise> {
    operator fun plus(other: Paise): Paise = Paise(Math.addExact(value, other.value))

    operator fun minus(other: Paise): Paise = Paise(Math.subtractExact(value, other.value))

    override fun compareTo(other: Paise): Int = value.compareTo(other.value)

    companion object {
        val ZERO = Paise(0)
    }
}

/** The total of these amounts. */
fun Iterable<Paise>.total(): Paise = fold(Paise.ZERO, Paise::plus)

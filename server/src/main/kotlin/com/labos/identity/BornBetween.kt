package com.labos.identity

import java.time.LocalDate

/** The days someone may have been born on, both included: one day for a birth date they know (ADR-128). */
data class BornBetween(
    val from: LocalDate,
    val until: LocalDate,
) {
    init {
        require(!from.isAfter(until)) { "A period starts before it ends" }
    }

    override fun toString(): String = "BornBetween(***)"

    companion object {
        /** Someone known to be born on [day]. */
        fun on(day: LocalDate): BornBetween = BornBetween(day, day)
    }
}

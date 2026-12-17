package com.labos.specimen.internal.domain

import com.labos.platform.FieldError
import com.labos.platform.IST
import java.time.Instant
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/** Days in India, from [from] to [until], both included: at most a year. */
@ConsistentCopyVisibility
internal data class Period private constructor(
    val from: LocalDate,
    val until: LocalDate,
) {
    /** When the period's first day starts. */
    val start: Instant get() = from.atStartOfDay(IST).toInstant()

    /** When the day after the period starts. */
    val end: Instant get() = until.plusDays(1).atStartOfDay(IST).toInstant()

    companion object {
        /** A year, leap day included. */
        const val MAX_DAYS = 366

        fun of(
            from: LocalDate,
            until: LocalDate,
        ): Period {
            if (until.isBefore(from)) throw InvalidPeriod(listOf(FieldError("until", "BeforeFrom")))
            if (ChronoUnit.DAYS.between(from, until) >= MAX_DAYS) throw InvalidPeriod(listOf(FieldError("until", "TooLong")))
            return Period(from, until)
        }
    }
}

/** The samples received in [period], and the rejections among them by reason, the most first (ADR-063). */
internal data class RejectionSummary(
    val period: Period,
    val received: Int,
    val reasons: List<Pair<RejectionReason, Int>>,
) {
    val rejected: Int get() = reasons.sumOf { it.second }
}

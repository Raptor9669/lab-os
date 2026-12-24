package com.labos.connect.internal.domain

import com.labos.platform.IST
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime

/**
 * When a site works, in IST (ADR-121): the [days] it opens on, and its hours. Closing at or before
 * the opening time is on the next day, so a site may work past midnight, and the same time twice is
 * open all day.
 */
data class WorkingHours(
    val days: Set<DayOfWeek>,
    val opens: LocalTime,
    val closes: LocalTime,
) {
    init {
        require(days.isNotEmpty()) { "A site opens on some day" }
    }

    /** Since when the site has been open at [at], without a break; null when it is closed. */
    fun openSince(at: Instant): Instant? {
        val today = at.atZone(IST).toLocalDate()
        var date = listOf(today, today.minusDays(1)).firstOrNull { it.dayOfWeek in days && at in it } ?: return null
        // A site open all day goes on from the day before; a week back is further than anyone asks.
        repeat(DAYS_IN_WEEK) {
            val before = date.minusDays(1)
            if (before.dayOfWeek !in days || closing(before) < opening(date)) return opening(date)
            date = before
        }
        return opening(date)
    }

    /** When the site next opens after [after]. */
    fun nextOpening(after: Instant): Instant {
        val today = after.atZone(IST).toLocalDate()
        return (0L..DAYS_IN_WEEK).map(today::plusDays).filter { it.dayOfWeek in days }.map(::opening).first { it > after }
    }

    private operator fun LocalDate.contains(at: Instant): Boolean = at >= opening(this) && at < closing(this)

    private fun opening(date: LocalDate): Instant = date.atTime(opens).atZone(IST).toInstant()

    private fun closing(date: LocalDate): Instant =
        (if (closes > opens) date else date.plusDays(1)).atTime(closes).atZone(IST).toInstant()

    private companion object {
        const val DAYS_IN_WEEK = 7
    }
}

/** Who hears that a device at a site stays offline, and in which hours. */
data class OfflineAlertSetting(
    val email: String,
    val hours: WorkingHours,
) {
    override fun toString(): String = "OfflineAlertSetting($hours)"
}

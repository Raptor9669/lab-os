package com.labos.connect.internal.domain

import com.labos.platform.IST
import com.labos.testkit.Verifies
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDateTime
import java.time.LocalTime

@Verifies("REQ-CONN-012")
internal class WorkingHoursTest {
    private val weekdays = DayOfWeek.entries.toSet() - DayOfWeek.SUNDAY

    @Test
    fun `a site is open from its opening time until its closing time, on its days`() {
        val hours = WorkingHours(weekdays, LocalTime.of(8, 0), LocalTime.of(20, 0))

        hours.openSince(ist("2026-12-22T07:59")) shouldBe null
        hours.openSince(ist("2026-12-22T08:00")) shouldBe ist("2026-12-22T08:00")
        hours.openSince(ist("2026-12-22T19:59")) shouldBe ist("2026-12-22T08:00")
        hours.openSince(ist("2026-12-22T20:00")) shouldBe null
        // 27 December 2026 is a Sunday.
        hours.openSince(ist("2026-12-27T12:00")) shouldBe null
        hours.nextOpening(ist("2026-12-26T21:00")) shouldBe ist("2026-12-28T08:00")
        hours.nextOpening(ist("2026-12-22T07:00")) shouldBe ist("2026-12-22T08:00")
    }

    @Test
    fun `a night shift belongs to the day it opens on, and a site open all day has no break at midnight`() {
        val night = WorkingHours(setOf(DayOfWeek.SATURDAY), LocalTime.of(20, 0), LocalTime.of(6, 0))
        night.openSince(ist("2026-12-27T05:00")) shouldBe ist("2026-12-26T20:00")
        night.openSince(ist("2026-12-26T05:00")) shouldBe null

        val allDay = WorkingHours(weekdays, LocalTime.MIDNIGHT, LocalTime.MIDNIGHT)
        allDay.openSince(ist("2026-12-23T00:05")) shouldBe ist("2026-12-21T00:00")
        allDay.openSince(ist("2026-12-27T00:05")) shouldBe null
        WorkingHours(setOf(DayOfWeek.MONDAY), LocalTime.of(8, 0), LocalTime.of(20, 0)).nextOpening(ist("2026-12-21T09:00")) shouldBe
            ist("2026-12-28T08:00")
    }

    private fun ist(at: String): Instant = LocalDateTime.parse(at).atZone(IST).toInstant()
}

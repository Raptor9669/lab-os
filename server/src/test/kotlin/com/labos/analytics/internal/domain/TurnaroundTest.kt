package com.labos.analytics.internal.domain

import com.labos.platform.FieldError
import com.labos.testkit.Verifies
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.time.Instant
import java.time.LocalDate

internal class TurnaroundTest {
    @Test
    @Verifies("REQ-ANLY-001")
    fun `minutes left round towards the due time, and are negative once it is past`() {
        val due = Instant.parse("2026-12-18T10:00:00Z")
        TatRules.minutesLeft(due, Instant.parse("2026-12-18T09:00:30Z")) shouldBe 59
        TatRules.minutesLeft(due, due) shouldBe 0
        TatRules.minutesLeft(due, Instant.parse("2026-12-18T10:00:01Z")) shouldBe -1
        TatRules.minutesLeft(due, Instant.parse("2026-12-18T11:30:00Z")) shouldBe -90
    }

    @Test
    @Verifies("REQ-ANLY-002")
    fun `a period is from the start of its first day to the end of its last, in India`() {
        val period = MisPeriod(LocalDate.parse("2026-12-01"), LocalDate.parse("2026-12-18"))
        period.start shouldBe Instant.parse("2026-11-30T18:30:00Z")
        period.end shouldBe Instant.parse("2026-12-18T18:30:00Z")
    }

    @Test
    @Verifies("REQ-ANLY-002")
    fun `a period ends by today, after it starts, and spans 93 days at most`() {
        val today = LocalDate.parse("2026-12-18")
        MisPeriod.errors(today.minusDays(92), today, today).shouldBeEmpty()
        MisPeriod.errors(today, today, today).shouldBeEmpty()
        MisPeriod.errors(today.minusDays(93), today, today) shouldBe listOf(FieldError("from", "Size"))
        MisPeriod.errors(today, today.minusDays(1), today) shouldBe listOf(FieldError("until", "Order"))
        MisPeriod.errors(today, today.plusDays(1), today) shouldBe listOf(FieldError("until", "Future"))
    }

    @Test
    fun `a stage follows the test result's status`() {
        TatStage.ofStatus("in-process") shouldBe TatStage.IN_PROCESS
        TatStage.ofStatus("to-validate") shouldBe TatStage.TO_VALIDATE
        TatStage.ofStatus("validated") shouldBe TatStage.TO_SIGN
    }
}

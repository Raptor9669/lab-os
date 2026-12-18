package com.labos.reporting.internal.domain

import com.labos.catalog.Tube
import com.labos.identity.Sex
import com.labos.results.ValueFlag
import com.labos.testkit.Verifies
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate

/** How reports write values (implementation guide §10.2). */
@Verifies("REQ-REPT-003")
class ReportFormatTest {
    @Test
    fun `times are in India's time, dates day first`() {
        ReportFormat.dateTime(Instant.parse("2026-12-16T03:42:00Z")) shouldBe "16-12-2026 09:12"
        ReportFormat.dateTime(Instant.parse("2026-12-31T18:30:00Z")) shouldBe "01-01-2027 00:00"
    }

    @Test
    fun `an age is written in its largest whole unit`() {
        val on = LocalDate.of(2026, 12, 16)

        ReportFormat.age(LocalDate.of(1992, 12, 17), on) shouldBe "33 years"
        ReportFormat.age(LocalDate.of(2025, 12, 16), on) shouldBe "1 year"
        ReportFormat.age(LocalDate.of(2026, 4, 1), on) shouldBe "8 months"
        ReportFormat.age(LocalDate.of(2026, 11, 16), on) shouldBe "1 month"
        ReportFormat.age(LocalDate.of(2026, 12, 4), on) shouldBe "12 days"
        ReportFormat.age(on, on) shouldBe "0 days"
    }

    @Test
    fun `a UCUM unit is printed in the same unit's usual letters`() {
        ReportFormat.unit("g/dL") shouldBe "g/dL"
        ReportFormat.unit("10*3/uL") shouldBe "10³/µL"
        ReportFormat.unit("10*12/L") shouldBe "10¹²/L"
        ReportFormat.unit("fL") shouldBe "fL"
        ReportFormat.unit("umol/L") shouldBe "µmol/L"
        ReportFormat.unit("U/L") shouldBe "U/L"
        ReportFormat.unit("u[IU]/mL") shouldBe "µIU/mL"
        ReportFormat.unit("{cells}/uL") shouldBe "cells/µL"
        ReportFormat.unit("mm/h") shouldBe "mm/h"
        ReportFormat.unit("%") shouldBe "%"
        ReportFormat.unit(null) shouldBe ""
    }

    @Test
    fun `a range shows its limits to the parameter's decimals, either of which may be open`() {
        ReportFormat.range(BigDecimal("12"), BigDecimal("15.5"), 1) shouldBe "12.0–15.5"
        ReportFormat.range(null, BigDecimal("200"), 0) shouldBe "≤ 200"
        ReportFormat.range(BigDecimal("40"), null, 2) shouldBe "≥ 40.00"
        ReportFormat.range(BigDecimal("0.5"), BigDecimal("1"), null) shouldBe "0.5–1"
        ReportFormat.range(null, null, 1) shouldBe ""
    }

    @Test
    fun `only a value outside its range, or an answer marked abnormal, is marked`() {
        ReportFormat.flag(ValueFlag.LOW) shouldBe "L"
        ReportFormat.flag(ValueFlag.HIGH) shouldBe "H"
        ReportFormat.flag(ValueFlag.ABNORMAL) shouldBe "A"
        ReportFormat.flag(ValueFlag.CRITICAL_LOW) shouldBe "LL"
        ReportFormat.flag(ValueFlag.CRITICAL_HIGH) shouldBe "HH"
        ValueFlag.entries.filterNot { it.marked }.forEach { ReportFormat.flag(it) shouldBe "" }
        ReportFormat.flag(null) shouldBe ""
    }

    @Test
    fun `sex and tube are written as labs write them`() {
        ReportFormat.sex(Sex.FEMALE) shouldBe "Female"
        ReportFormat.sex(Sex.OTHER) shouldBe "Other"
        ReportFormat.tube(Tube.EDTA) shouldBe "EDTA"
        ReportFormat.tube(Tube.SERUM) shouldBe "Serum"
    }
}

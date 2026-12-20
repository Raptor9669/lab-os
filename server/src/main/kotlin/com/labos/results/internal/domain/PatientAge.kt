package com.labos.results.internal.domain

import com.labos.platform.IST
import java.time.Instant
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/** The age reference ranges go by: the patient's on the day their sample was collected, in IST. */
internal object PatientAge {
    /** The age in days of someone born on [birthDate] when their sample was [collectedAt]; never below zero. */
    fun inDays(
        birthDate: LocalDate,
        collectedAt: Instant,
    ): Int = Math.toIntExact(ChronoUnit.DAYS.between(birthDate, collectedAt.atZone(IST).toLocalDate()).coerceAtLeast(0))
}

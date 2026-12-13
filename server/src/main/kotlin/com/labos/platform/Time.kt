package com.labos.platform

import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit

/** Indian Standard Time. Timestamps are stored in UTC and shown in IST (implementation guide §6.2). */
val IST: ZoneId = ZoneId.of("Asia/Kolkata")

/**
 * The current time, truncated to the microsecond precision PostgreSQL stores, so a value read
 * back equals the value written. Inject [Clock]; never call `Instant.now()` (guide §5.3).
 */
fun Clock.nowMicros(): Instant = instant().truncatedTo(ChronoUnit.MICROS)

fun Instant.atUtc(): OffsetDateTime = atOffset(ZoneOffset.UTC)

/** Today's date in India: the day ages, financial years and daily numbers count from. */
fun Clock.todayInIst(): LocalDate = instant().atZone(IST).toLocalDate()

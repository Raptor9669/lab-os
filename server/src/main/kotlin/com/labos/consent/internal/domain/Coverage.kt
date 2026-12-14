package com.labos.consent.internal.domain

import com.labos.identity.PatientId
import com.labos.identity.PatientLabel
import com.labos.platform.FieldError
import java.time.Instant
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.Base64
import java.util.UUID

/** The days in India a coverage report covers (REQ-CONS-011): from [from] to [until], both included, at most [MAX_DAYS]. */
@ConsistentCopyVisibility
internal data class CoveragePeriod private constructor(
    val from: LocalDate,
    val until: LocalDate,
) {
    /** Every day of the period, in order. */
    val days: List<LocalDate> get() = from.datesUntil(until.plusDays(1)).toList()

    companion object {
        /** A year, leap day included. */
        const val MAX_DAYS = 366

        fun of(
            from: LocalDate,
            until: LocalDate,
        ): CoveragePeriod {
            if (until.isBefore(from)) throw InvalidCoveragePeriod(listOf(FieldError("until", "BeforeFrom")))
            if (ChronoUnit.DAYS.between(from, until) >= MAX_DAYS) throw InvalidCoveragePeriod(listOf(FieldError("until", "TooLong")))
            return CoveragePeriod(from, until)
        }
    }
}

/** The patients registered on [day], and how many of them have consent, by the channel of each one's first capture. */
internal data class DayCoverage(
    val day: LocalDate,
    val registered: Int,
    val consentedBy: Map<CaptureChannel, Int>,
) {
    val consented: Int get() = consentedBy.values.sum()

    fun consentedBy(channel: CaptureChannel): Int = consentedBy[channel] ?: 0
}

/** How many of the patients registered in [period] have consent, day by day. */
internal data class CoverageReport(
    val period: CoveragePeriod,
    val days: List<DayCoverage>,
) {
    val registered: Int get() = days.sumOf { it.registered }
    val consented: Int get() = days.sumOf { it.consented }
}

/** A patient's registration, as consent heard of it. */
internal data class Registration(
    val patientId: PatientId,
    val registeredAt: Instant,
)

/** A patient registered without consent, with what the list shows of them. */
internal data class UnconsentedPatient(
    val registration: Registration,
    val label: PatientLabel,
)

/** One page of the patients registered without consent, newest first, and where the next one starts. */
internal data class UnconsentedPage<T>(
    val items: List<T>,
    val next: CoverageCursor?,
)

/** Where the next page of patients without consent starts: after this registration, newest first. */
internal data class CoverageCursor(
    val registeredAt: Instant,
    val patientId: UUID,
) {
    fun encode(): String = Base64.getUrlEncoder().withoutPadding().encodeToString("$VERSION|$registeredAt|$patientId".toByteArray())

    companion object {
        private const val VERSION = "1"
        private const val PARTS = 3

        fun decode(cursor: String): CoverageCursor {
            val parts =
                runCatching { String(Base64.getUrlDecoder().decode(cursor)).split('|') }.getOrNull()
                    ?.takeIf { it.size == PARTS && it[0] == VERSION }
                    ?: throw InvalidCoverageCursor()
            val registeredAt = runCatching { Instant.parse(parts[1]) }.getOrNull() ?: throw InvalidCoverageCursor()
            val patientId = runCatching { UUID.fromString(parts[2]) }.getOrNull() ?: throw InvalidCoverageCursor()
            return CoverageCursor(registeredAt, patientId)
        }
    }
}

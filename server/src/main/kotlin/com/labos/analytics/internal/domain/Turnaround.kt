package com.labos.analytics.internal.domain

import com.labos.platform.FieldError
import com.labos.platform.IST
import com.labos.platform.SiteId
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.UUID

/** A visit's priority, as orders records it. */
enum class Priority(
    val code: String,
) {
    ROUTINE("routine"),
    URGENT("urgent"),
    ;

    companion object {
        fun fromCode(code: String): Priority = entries.first { it.code == code }
    }
}

/** Where a test not yet authorised stands: in process, waiting to be validated, or waiting to be signed. */
enum class TatStage(
    val code: String,
) {
    IN_PROCESS("in-process"),
    TO_VALIDATE("to-validate"),
    TO_SIGN("to-sign"),
    ;

    companion object {
        /** The stage of a test result whose status, as results records it, is [status]. */
        fun ofStatus(status: String): TatStage =
            when (status) {
                "in-process" -> IN_PROCESS
                "to-validate" -> TO_VALIDATE
                "validated" -> TO_SIGN
                else -> error("A test $status is on no one's board")
            }
    }
}

/**
 * The TAT board's limits (ADR-086). A test's target is the catalogue's, of the test version it was
 * ordered with, and applies to the lab clock: receipt to authorisation.
 */
object TatRules {
    /** The most tests the board lists, due first. */
    const val BOARD_SIZE = 300

    /** Whole minutes from [now] until [due]: negative once it is past, rounded towards it. */
    fun minutesLeft(
        due: Instant,
        now: Instant,
    ): Long = Math.floorDiv(Duration.between(now, due).toSeconds(), SECONDS_A_MINUTE)

    private const val SECONDS_A_MINUTE = 60L
}

/** A test not yet authorised, on the TAT board. */
data class TatBoardItem(
    val testResultId: UUID,
    val sampleId: String,
    val visitNumber: String,
    val testCode: String,
    val testName: String,
    val priority: Priority,
    val stage: TatStage,
    val receivedAt: Instant,
    val dueAt: Instant,
)

/** A site's TAT board read at [at]: the [items] due first of its [total] tests not yet authorised, [breached] of them past due. */
data class TatBoard(
    val siteId: SiteId,
    val siteName: String,
    val at: Instant,
    val total: Int,
    val breached: Int,
    val items: List<TatBoardItem>,
)

/** A MIS period: from the start of [from] to the end of [until] in India, both days included. */
data class MisPeriod(
    val from: LocalDate,
    val until: LocalDate,
) {
    val start: Instant get() = from.atStartOfDay(IST).toInstant()
    val end: Instant get() = until.plusDays(1).atStartOfDay(IST).toInstant()

    companion object {
        /** The longest period, in days, both ends included. */
        const val MAX_DAYS = 93L

        /** The errors of a period from [from] to [until], given that today is [today]; empty when it's valid. */
        fun errors(
            from: LocalDate,
            until: LocalDate,
            today: LocalDate,
        ): List<FieldError> =
            when {
                until.isBefore(from) -> listOf(FieldError("until", "Order"))
                until.isAfter(today) -> listOf(FieldError("until", "Future"))
                ChronoUnit.DAYS.between(from, until) >= MAX_DAYS -> listOf(FieldError("from", "Size"))
                else -> emptyList()
            }
    }
}

/** Visits registered on [day], by priority. */
data class DailyRegistrations(
    val day: LocalDate,
    val routine: Int,
    val urgent: Int,
)

/** Money taken and refunded by [method], in paise. */
data class Collection(
    val method: String,
    val takenPaise: Long,
    val refundedPaise: Long,
)

/** A site's reports not yet authorised, as they stand. */
data class PendingReports(
    val awaitingResults: Int,
    val awaitingSignature: Int,
    val beingAmended: Int,
)

/** The turnaround of a test's results of one priority validated in the period and since authorised, in whole minutes. */
data class TestTurnaround(
    val testCode: String,
    val testName: String,
    val priority: Priority,
    val authorised: Int,
    val withinTarget: Int,
    val medianLabMinutes: Int,
    val p90LabMinutes: Int,
    val medianTransportMinutes: Int,
)

/** Visits of one priority registered in the period, those whose report was sent, and the median minutes to its first sending. */
data class PatientTurnaround(
    val priority: Priority,
    val registered: Int,
    val delivered: Int,
    val medianMinutes: Int?,
)

/** Rejected samples of one reason. */
data class Rejections(
    val reason: String,
    val count: Int,
)

/** Critical alerts opened in the period: called by their due time, called after it, and not called and past due now. */
data class CriticalCalls(
    val opened: Int,
    val calledInTime: Int,
    val calledLate: Int,
    val openPastDue: Int,
)

/** The lab's QC violations raised in the period, and how many are resolved. */
data class QcViolations(
    val raised: Int,
    val resolved: Int,
)

/** A site's MIS over a period. */
data class Mis(
    val siteId: SiteId,
    val siteName: String,
    val period: MisPeriod,
    val registrations: List<DailyRegistrations>,
    val collections: List<Collection>,
    val pendingReports: PendingReports,
    val turnaround: List<TestTurnaround>,
    val patientTurnaround: List<PatientTurnaround>,
    val rejections: List<Rejections>,
    val criticalCalls: CriticalCalls,
    val qcViolations: QcViolations,
)

package com.labos.consent.internal.app

import com.labos.consent.internal.domain.BreachDeadlines
import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration

/**
 * The breach register's time limits, from when the lab became aware of an incident, and how many
 * patients each pass of the sender tells (ADR-034). A deployment may set shorter limits, as its
 * own targets, never longer ones than the law's.
 */
@ConfigurationProperties("labos.consent.breaches")
internal data class BreachProperties(
    /** CERT-In's Directions of April 2022, direction (ii): 6 hours. */
    val certInWithin: Duration = CERT_IN_LIMIT,
    /** DPDP Rules 7(2)(b): 72 hours, unless the Board allows longer. */
    val boardReportWithin: Duration = BOARD_REPORT_LIMIT,
    val sendBatch: Int = DEFAULT_BATCH,
) {
    init {
        require(certInWithin.isPositive && certInWithin <= CERT_IN_LIMIT) { "CERT-In must be told within 6 hours at most" }
        require(boardReportWithin.isPositive && boardReportWithin <= BOARD_REPORT_LIMIT) {
            "The Board's report is due within 72 hours at most (DPDP Rules 7(2)(b))"
        }
        require(sendBatch in 1..MAX_BATCH) { "labos.consent.breaches.send-batch is 1 to $MAX_BATCH" }
    }

    val deadlines: BreachDeadlines get() = BreachDeadlines(certInWithin, boardReportWithin)

    private companion object {
        val CERT_IN_LIMIT: Duration = Duration.ofHours(6)
        val BOARD_REPORT_LIMIT: Duration = Duration.ofHours(72)
        const val DEFAULT_BATCH = 100
        const val MAX_BATCH = 1000
    }
}

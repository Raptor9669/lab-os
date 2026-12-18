package com.labos.reporting.internal.domain

import com.labos.platform.FieldError
import com.labos.platform.InvalidInput

/** How the lab's reports print (implementation guide §10.2). */
data class ReportSettings(
    /**
     * How many of the patient's earlier results of each test a report shows beside the current
     * one, the latest first; none turns cumulative reports off (ADR-075).
     */
    val earlierResults: Int,
    /** Zero for a lab that has never changed them, which has the defaults. */
    val version: Int,
) {
    init {
        require(earlierResults in EARLIER_RESULTS) { "A report shows $EARLIER_RESULTS earlier results" }
    }

    companion object {
        val EARLIER_RESULTS = 0..3
        val DEFAULT = ReportSettings(earlierResults = 0, version = 0)
    }
}

class InvalidReportSettings(
    errors: List<FieldError>,
) : InvalidInput("REPORTING_REPORT_SETTINGS_INVALID", "The report settings aren't valid", errors)

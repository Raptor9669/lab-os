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
    /** The room the lab's pre-printed stationery takes, when it has some (ADR-077); null for plain paper only. */
    val letterhead: Letterhead? = null,
    /** How a report lays out its departments (ADR-078). */
    val departments: DepartmentLayout = DepartmentLayout.TOGETHER,
    /** How the lab's reports look (ADR-155). */
    val appearance: ReportAppearance = ReportAppearance(),
) {
    init {
        require(earlierResults in EARLIER_RESULTS) { "A report shows $EARLIER_RESULTS earlier results" }
    }

    companion object {
        val EARLIER_RESULTS = 0..3
        val DEFAULT = ReportSettings(earlierResults = 0, version = 0)
    }
}

/**
 * The room a lab's pre-printed letterhead takes at the top and bottom of an A4 page, in millimetres
 * (plan §3.8): a copy for it prints inside these margins, without our header (ADR-077).
 */
data class Letterhead(
    val topMm: Int,
    val bottomMm: Int,
) {
    init {
        require(topMm in TOP_MM && bottomMm in BOTTOM_MM) { "A letterhead takes $TOP_MM mm at the top and $BOTTOM_MM mm at the bottom" }
    }

    companion object {
        val TOP_MM = 20..120
        val BOTTOM_MM = 15..60
    }
}

/** How a report lays out the departments of its tests (ADR-078). */
enum class DepartmentLayout(
    val code: String,
) {
    /** Every test together, in the order the visit has them. */
    TOGETHER("together"),

    /** The tests by department, each department under its heading. */
    HEADED("headed"),

    /** The tests by department, each department under its heading and on a page of its own. */
    OWN_PAGE("own-page"),
    ;

    companion object {
        fun fromCode(
            code: String,
        ): DepartmentLayout = checkNotNull(entries.firstOrNull { it.code == code }) { "No department layout $code" }
    }
}

class InvalidReportSettings(
    errors: List<FieldError>,
) : InvalidInput("REPORTING_REPORT_SETTINGS_INVALID", "The report settings aren't valid", errors)

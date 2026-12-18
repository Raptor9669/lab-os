package com.labos.reporting.internal.app

import com.labos.platform.ActorContext
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.FieldError
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.StaleVersion
import com.labos.platform.TenantContext
import com.labos.platform.nowMicros
import com.labos.reporting.internal.ReportingPermissions
import com.labos.reporting.internal.db.ReportSettingsRepository
import com.labos.reporting.internal.domain.DepartmentLayout
import com.labos.reporting.internal.domain.InvalidReportSettings
import com.labos.reporting.internal.domain.Letterhead
import com.labos.reporting.internal.domain.ReportSettings
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/**
 * The lab admin sets how the lab's reports print (implementation guide §10.2). A change applies to
 * reports rendered from then on: a signed version keeps what it printed.
 */
@Service
internal class ConfigureReports(
    private val policy: Policy,
    private val settings: ReportSettingsRepository,
    private val auditLog: AuditLog,
    private val clock: Clock,
) {
    /** The lab's report settings. */
    @Transactional(readOnly = true)
    fun settings(): ReportSettings {
        policy.require(ReportingPermissions.CONFIGURE_REPORTS, Purpose.CARE)
        return settings.current()
    }

    /** Changes the lab's report settings, if they are still at [expectedVersion]. */
    @Transactional
    fun change(
        expectedVersion: Int,
        earlierResults: Int,
        letterhead: LetterheadMargins? = null,
        departments: DepartmentLayout = DepartmentLayout.TOGETHER,
    ): ReportSettings {
        policy.require(ReportingPermissions.CONFIGURE_REPORTS, Purpose.CARE)
        val errors =
            buildList {
                if (earlierResults !in ReportSettings.EARLIER_RESULTS) add(FieldError("earlierResults", "OutOfRange"))
                if (letterhead != null && letterhead.topMm !in Letterhead.TOP_MM) add(FieldError("letterhead.topMm", "OutOfRange"))
                if (letterhead != null && letterhead.bottomMm !in Letterhead.BOTTOM_MM) add(FieldError("letterhead.bottomMm", "OutOfRange"))
            }
        if (errors.isNotEmpty()) throw InvalidReportSettings(errors)
        val changed =
            ReportSettings(earlierResults, expectedVersion + 1, letterhead?.let { Letterhead(it.topMm, it.bottomMm) }, departments)
        val user = checkNotNull(ActorContext.current().userId) { "Staff change the settings" }
        if (!settings.save(changed, expectedVersion, clock.nowMicros(), user)) throw StaleVersion()
        auditLog.record(
            AuditEntry(
                "reporting.report-settings.changed",
                "reporting.report-settings",
                TenantContext.current().value,
                Purpose.CARE,
                listOfNotNull(
                    "earlierResults" to earlierResults,
                    "departments" to departments.code,
                    letterhead?.let { "letterheadTopMm" to it.topMm },
                    letterhead?.let { "letterheadBottomMm" to it.bottomMm },
                ).toMap(),
            ),
        )
        return changed
    }
}

/** The room asked for a letterhead, before it is checked (ADR-077). */
internal data class LetterheadMargins(
    val topMm: Int,
    val bottomMm: Int,
)

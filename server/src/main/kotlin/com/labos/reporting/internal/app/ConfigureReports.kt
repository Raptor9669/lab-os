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
import com.labos.reporting.internal.domain.InvalidReportSettings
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
    ): ReportSettings {
        policy.require(ReportingPermissions.CONFIGURE_REPORTS, Purpose.CARE)
        if (earlierResults !in ReportSettings.EARLIER_RESULTS) {
            throw InvalidReportSettings(listOf(FieldError("earlierResults", "OutOfRange")))
        }
        val changed = ReportSettings(earlierResults, expectedVersion + 1)
        val user = checkNotNull(ActorContext.current().userId) { "Staff change the settings" }
        if (!settings.save(changed, expectedVersion, clock.nowMicros(), user)) throw StaleVersion()
        auditLog.record(
            AuditEntry(
                "reporting.report-settings.changed",
                "reporting.report-settings",
                TenantContext.current().value,
                Purpose.CARE,
                mapOf("earlierResults" to earlierResults),
            ),
        )
        return changed
    }
}

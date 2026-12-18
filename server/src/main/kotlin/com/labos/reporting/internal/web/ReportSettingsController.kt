package com.labos.reporting.internal.web

import com.labos.platform.ETags
import com.labos.platform.Purpose
import com.labos.platform.Requires
import com.labos.reporting.internal.ReportingPermissions
import com.labos.reporting.internal.app.ConfigureReports
import com.labos.reporting.internal.app.LetterheadMargins
import com.labos.reporting.internal.domain.DepartmentLayout
import com.labos.reporting.internal.domain.ReportSettings
import com.labos.reporting.internal.web.api.SettingsApi
import com.labos.reporting.internal.web.api.model.ReportSettingsChange
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.RestController
import com.labos.reporting.internal.web.api.model.DepartmentLayout as DepartmentLayoutView
import com.labos.reporting.internal.web.api.model.Letterhead as LetterheadView
import com.labos.reporting.internal.web.api.model.ReportSettings as ReportSettingsView

/** How the lab's reports print (ADR-075). */
@RestController
internal class ReportSettingsController(
    private val configure: ConfigureReports,
) : SettingsApi {
    @Requires(ReportingPermissions.CONFIGURE_REPORTS, Purpose.CARE)
    override fun getReportSettings(): ResponseEntity<ReportSettingsView> = respond(configure.settings())

    @Requires(ReportingPermissions.CONFIGURE_REPORTS, Purpose.CARE)
    override fun changeReportSettings(
        ifMatch: String,
        reportSettingsChange: ReportSettingsChange,
    ): ResponseEntity<ReportSettingsView> =
        respond(
            configure.change(
                ETags.expectedVersion(ifMatch),
                reportSettingsChange.earlierResults,
                reportSettingsChange.letterhead?.let { LetterheadMargins(it.topMm, it.bottomMm) },
                DepartmentLayout.fromCode((reportSettingsChange.departments ?: DepartmentLayoutView.TOGETHER).value),
            ),
        )

    private fun respond(settings: ReportSettings): ResponseEntity<ReportSettingsView> =
        ResponseEntity.ok().eTag(ETags.of(settings.version)).body(
            ReportSettingsView(
                earlierResults = settings.earlierResults,
                version = settings.version,
                letterhead = settings.letterhead?.let { LetterheadView(it.topMm, it.bottomMm) },
                departments = DepartmentLayoutView.forValue(settings.departments.code),
            ),
        )
}

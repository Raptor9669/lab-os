package com.labos.reporting.internal.web

import com.labos.platform.ETags
import com.labos.platform.Purpose
import com.labos.platform.Requires
import com.labos.reporting.internal.ReportingPermissions
import com.labos.reporting.internal.app.ConfigureReports
import com.labos.reporting.internal.app.LetterheadMargins
import com.labos.reporting.internal.app.ReportSettingsForm
import com.labos.reporting.internal.app.SampleReports
import com.labos.reporting.internal.domain.DepartmentLayout
import com.labos.reporting.internal.domain.PageSide
import com.labos.reporting.internal.domain.ReportSettings
import com.labos.reporting.internal.domain.Typeface
import com.labos.reporting.internal.web.api.SettingsApi
import com.labos.reporting.internal.web.api.model.ReportSettingsChange
import org.springframework.core.io.ByteArrayResource
import org.springframework.core.io.Resource
import org.springframework.http.CacheControl
import org.springframework.http.ContentDisposition
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.multipart.MultipartFile
import com.labos.reporting.internal.web.api.model.DepartmentLayout as DepartmentLayoutView
import com.labos.reporting.internal.web.api.model.Letterhead as LetterheadView
import com.labos.reporting.internal.web.api.model.PageSide as PageSideView
import com.labos.reporting.internal.web.api.model.ReportAppearance as AppearanceView
import com.labos.reporting.internal.web.api.model.ReportSettings as ReportSettingsView
import com.labos.reporting.internal.web.api.model.Typeface as TypefaceView

/** How the lab's reports print and look (ADR-075, ADR-155). */
@RestController
internal class ReportSettingsController(
    private val configure: ConfigureReports,
    private val samples: SampleReports,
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
                (reportSettingsChange.appearance ?: AppearanceView()).let { appearance ->
                    ReportSettingsForm(
                        earlierResults = reportSettingsChange.earlierResults,
                        letterhead = reportSettingsChange.letterhead?.let { LetterheadMargins(it.topMm, it.bottomMm) },
                        departments = DepartmentLayout.fromCode((reportSettingsChange.departments ?: DepartmentLayoutView.TOGETHER).value),
                        typeface = Typeface.fromCode((appearance.typeface ?: TypefaceView.SANS).value),
                        signatureSide = PageSide.fromCode((appearance.signatureSide ?: PageSideView.LEFT).value),
                        symbolSide = PageSide.fromCode((appearance.symbolSide ?: PageSideView.RIGHT).value),
                        footer = appearance.footer,
                    )
                },
            ),
        )

    @Requires(ReportingPermissions.CONFIGURE_REPORTS, Purpose.CARE)
    override fun uploadReportLogo(
        ifMatch: String,
        file: MultipartFile,
    ): ResponseEntity<ReportSettingsView> = respond(configure.uploadLogo(ETags.expectedVersion(ifMatch), file.bytes))

    @Requires(ReportingPermissions.CONFIGURE_REPORTS, Purpose.CARE)
    override fun removeReportLogo(ifMatch: String): ResponseEntity<ReportSettingsView> =
        respond(configure.removeLogo(ETags.expectedVersion(ifMatch)))

    @Requires(ReportingPermissions.CONFIGURE_REPORTS, Purpose.CARE)
    override fun getSampleReport(): ResponseEntity<Resource> =
        ResponseEntity
            .ok()
            .contentType(MediaType.APPLICATION_PDF)
            .cacheControl(CacheControl.noStore().cachePrivate())
            .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.inline().filename("sample-report.pdf").build().toString())
            .body(ByteArrayResource(samples.pdf()))

    private fun respond(settings: ReportSettings): ResponseEntity<ReportSettingsView> =
        ResponseEntity.ok().eTag(ETags.of(settings.version)).body(
            ReportSettingsView(
                earlierResults = settings.earlierResults,
                version = settings.version,
                letterhead = settings.letterhead?.let { LetterheadView(it.topMm, it.bottomMm) },
                departments = DepartmentLayoutView.forValue(settings.departments.code),
                appearance =
                    AppearanceView(
                        typeface = TypefaceView.forValue(settings.appearance.typeface.code),
                        signatureSide = PageSideView.forValue(settings.appearance.signatureSide.code),
                        symbolSide = PageSideView.forValue(settings.appearance.symbolSide.code),
                        footer = settings.appearance.footer,
                    ),
                logo = settings.appearance.logo != null,
            ),
        )
}

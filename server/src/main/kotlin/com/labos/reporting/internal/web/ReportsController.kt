package com.labos.reporting.internal.web

import com.labos.platform.Idempotency
import com.labos.platform.IdempotentResponse
import com.labos.platform.Purpose
import com.labos.platform.Requires
import com.labos.platform.execute
import com.labos.reporting.ReportId
import com.labos.reporting.ReportVersionId
import com.labos.reporting.internal.ReportingPermissions
import com.labos.reporting.internal.app.AmendReports
import com.labos.reporting.internal.app.FindReports
import com.labos.reporting.internal.app.PrintLetterheadCopies
import com.labos.reporting.internal.domain.ReportStatus
import com.labos.reporting.internal.web.api.ReportsApi
import com.labos.reporting.internal.web.api.model.NewAmendment
import com.labos.reporting.internal.web.api.model.ReportDetails
import com.labos.reporting.internal.web.api.model.ReportList
import com.labos.results.TestResultId
import org.springframework.core.io.ByteArrayResource
import org.springframework.core.io.Resource
import org.springframework.http.CacheControl
import org.springframework.http.ContentDisposition
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.RestController
import java.util.UUID
import com.labos.reporting.internal.web.api.model.ReportStatus as ReportStatusView

/** Each visit's report, from draft to ready (contract: contracts/openapi/reporting/reporting.yaml). */
@RestController
internal class ReportsController(
    private val find: FindReports,
    private val amend: AmendReports,
    private val letterheadCopies: PrintLetterheadCopies,
    private val idempotency: Idempotency,
) : ReportsApi {
    @Requires(ReportingPermissions.VIEW, Purpose.CARE)
    override fun listReports(status: ReportStatusView?): ResponseEntity<ReportList> =
        ResponseEntity.ok(ReportList(items = find.queue(status?.let { ReportStatus.fromCode(it.value) }).map { it.toSummary() }))

    @Requires(ReportingPermissions.VIEW, Purpose.CARE)
    override fun getReport(reportId: UUID): ResponseEntity<ReportDetails> = ResponseEntity.ok(find.details(ReportId(reportId)).toDetails())

    @Requires(ReportingPermissions.AMEND, Purpose.CARE)
    override fun amendReport(
        reportId: UUID,
        idempotencyKey: UUID,
        newAmendment: NewAmendment,
    ): ResponseEntity<ReportDetails> =
        idempotency
            .execute(idempotencyKey, AMEND, mapOf("report" to reportId, "amendment" to newAmendment)) {
                amend.start(ReportId(reportId), newAmendment.reason, newAmendment.testResultIds.map(::TestResultId))
                IdempotentResponse.ok(find.details(ReportId(reportId)).toDetails())
            }.toResponseEntity()

    @Requires(ReportingPermissions.VIEW, Purpose.CARE)
    override fun getReportPreview(reportId: UUID): ResponseEntity<Resource> {
        val pdf = find.preview(ReportId(reportId))
        return ResponseEntity
            .ok()
            .contentType(MediaType.APPLICATION_PDF)
            .cacheControl(CacheControl.noStore())
            .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.inline().filename("report-preview.pdf").build().toString())
            .body(ByteArrayResource(pdf))
    }

    @Requires(ReportingPermissions.VIEW, Purpose.CARE)
    override fun getReportVersionPdf(
        reportId: UUID,
        versionId: UUID,
    ): ResponseEntity<Resource> {
        val pdf = find.versionPdf(ReportId(reportId), ReportVersionId(versionId))
        return ResponseEntity
            .ok()
            .contentType(MediaType.APPLICATION_PDF)
            .cacheControl(CacheControl.noStore().cachePrivate())
            .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.inline().filename("report-$versionId.pdf").build().toString())
            .body(ByteArrayResource(pdf))
    }

    @Requires(ReportingPermissions.VIEW, Purpose.CARE)
    override fun getReportVersionLetterheadCopy(
        reportId: UUID,
        versionId: UUID,
    ): ResponseEntity<Resource> {
        val pdf = letterheadCopies.pdf(ReportId(reportId), ReportVersionId(versionId))
        return ResponseEntity
            .ok()
            .contentType(MediaType.APPLICATION_PDF)
            .cacheControl(CacheControl.noStore().cachePrivate())
            .header(
                HttpHeaders.CONTENT_DISPOSITION,
                ContentDisposition.inline().filename("report-$versionId-letterhead.pdf").build().toString(),
            ).body(ByteArrayResource(pdf))
    }

    private companion object {
        const val AMEND = "reporting.report.amend"
    }
}

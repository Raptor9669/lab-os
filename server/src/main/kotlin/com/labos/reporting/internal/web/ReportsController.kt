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
import com.labos.reporting.internal.app.CallOffAmendment
import com.labos.reporting.internal.app.CommentOnReports
import com.labos.reporting.internal.app.FindReports
import com.labos.reporting.internal.app.PrintCopies
import com.labos.reporting.internal.app.ReturnTests
import com.labos.reporting.internal.app.VoidReports
import com.labos.reporting.internal.domain.ReportStatus
import com.labos.reporting.internal.web.api.ReportsApi
import com.labos.reporting.internal.web.api.model.NewAmendment
import com.labos.reporting.internal.web.api.model.NewTestReturn
import com.labos.reporting.internal.web.api.model.ReportCommentText
import com.labos.reporting.internal.web.api.model.ReportDetails
import com.labos.reporting.internal.web.api.model.ReportList
import com.labos.reporting.internal.web.api.model.ReportVoiding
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
    private val callOff: CallOffAmendment,
    private val voidReports: VoidReports,
    private val returnTests: ReturnTests,
    private val comments: CommentOnReports,
    private val copies: PrintCopies,
    private val idempotency: Idempotency,
) : ReportsApi {
    @Requires(ReportingPermissions.VIEW, Purpose.CARE)
    override fun listReports(
        status: ReportStatusView?,
        visitNumber: String?,
        forMyCoSignature: Boolean?,
    ): ResponseEntity<ReportList> {
        val queue = find.queue(status?.let { ReportStatus.fromCode(it.value) }, visitNumber, forMyCoSignature == true)
        return ResponseEntity.ok(ReportList(items = queue.rows.map { it.toSummary() }, more = queue.more))
    }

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
                amend.start(
                    ReportId(reportId),
                    newAmendment.reason,
                    newAmendment.testResultIds.map(::TestResultId),
                    newAmendment.withdrawnTestResultIds.orEmpty().map(::TestResultId),
                )
                IdempotentResponse.ok(find.details(ReportId(reportId)).toDetails())
            }.toResponseEntity()

    @Requires(ReportingPermissions.AMEND, Purpose.CARE)
    override fun callOffAmendment(reportId: UUID): ResponseEntity<ReportDetails> {
        callOff.callOff(ReportId(reportId))
        return ResponseEntity.ok(find.details(ReportId(reportId)).toDetails())
    }

    @Requires(ReportingPermissions.AMEND, Purpose.CARE)
    override fun voidReport(
        reportId: UUID,
        idempotencyKey: UUID,
        reportVoiding: ReportVoiding,
    ): ResponseEntity<ReportDetails> =
        idempotency
            .execute(idempotencyKey, VOID, mapOf("report" to reportId, "voiding" to reportVoiding)) {
                voidReports.void(ReportId(reportId), reportVoiding.reason)
                IdempotentResponse.ok(find.details(ReportId(reportId)).toDetails())
            }.toResponseEntity()

    @Requires(ReportingPermissions.RETURN_TESTS, Purpose.CARE)
    override fun returnReportTests(
        reportId: UUID,
        idempotencyKey: UUID,
        newTestReturn: NewTestReturn,
    ): ResponseEntity<ReportDetails> =
        idempotency
            .execute(idempotencyKey, RETURN_TESTS, mapOf("report" to reportId, "return" to newTestReturn)) {
                returnTests.sendBack(ReportId(reportId), newTestReturn.testResultIds.map(::TestResultId), newTestReturn.reason)
                IdempotentResponse.ok(find.details(ReportId(reportId)).toDetails())
            }.toResponseEntity()

    @Requires(ReportingPermissions.AUTHORISE, Purpose.CARE)
    override fun writeReportComment(
        reportId: UUID,
        reportCommentText: ReportCommentText,
    ): ResponseEntity<ReportDetails> {
        comments.write(ReportId(reportId), reportCommentText.text)
        return ResponseEntity.ok(find.details(ReportId(reportId)).toDetails())
    }

    @Requires(ReportingPermissions.AUTHORISE, Purpose.CARE)
    override fun removeReportComment(reportId: UUID): ResponseEntity<ReportDetails> {
        comments.remove(ReportId(reportId))
        return ResponseEntity.ok(find.details(ReportId(reportId)).toDetails())
    }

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
    override fun getReportVersionMarkedCopy(
        reportId: UUID,
        versionId: UUID,
    ): ResponseEntity<Resource> {
        val pdf = copies.marked(ReportId(reportId), ReportVersionId(versionId))
        return ResponseEntity
            .ok()
            .contentType(MediaType.APPLICATION_PDF)
            .cacheControl(CacheControl.noStore().cachePrivate())
            .header(
                HttpHeaders.CONTENT_DISPOSITION,
                ContentDisposition.inline().filename("report-$versionId-not-in-force.pdf").build().toString(),
            ).body(ByteArrayResource(pdf))
    }

    @Requires(ReportingPermissions.VIEW, Purpose.CARE)
    override fun getReportVersionLetterheadCopy(
        reportId: UUID,
        versionId: UUID,
    ): ResponseEntity<Resource> {
        val pdf = copies.onLetterhead(ReportId(reportId), ReportVersionId(versionId))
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
        const val VOID = "reporting.report.void"
        const val RETURN_TESTS = "reporting.report.return-tests"
    }
}

package com.labos.reporting.internal.app

import com.labos.platform.ActorContext
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.Entitlements
import com.labos.platform.FieldError
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import com.labos.platform.nowMicros
import com.labos.reporting.ReportId
import com.labos.reporting.internal.ReportingFeatures
import com.labos.reporting.internal.ReportingPermissions
import com.labos.reporting.internal.db.ReportRepository
import com.labos.reporting.internal.domain.InvalidComment
import com.labos.reporting.internal.domain.Report
import com.labos.reporting.internal.domain.ReportNotCommentable
import com.labos.reporting.internal.domain.SignatoryComment
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/**
 * What a signatory writes on one patient's report before it is signed (REQ-REPT-045, ADR-157). A person
 * writes it and nothing suggests it. The next version prints it, and whoever signs that version signs it
 * too. A signing under way stops, as the report no longer prints what was signed.
 */
@Service
internal class CommentOnReports(
    private val entitlements: Entitlements,
    private val policy: Policy,
    private val reports: ReportRepository,
    private val coSignings: CoSignings,
    private val auditLog: AuditLog,
    private val clock: Clock,
) {
    /** Keeps [text] as [id]'s comment, in place of any before it. Saving the same text says it was read again. */
    @Transactional
    fun write(
        id: ReportId,
        text: String,
    ) {
        val report = locked(id)
        val written = text.trim()
        if (written.isEmpty() || written.length > SignatoryComment.MAX_LENGTH) {
            throw InvalidComment(listOf(FieldError("text", if (written.isEmpty()) "Required" else "Size")))
        }
        val by = checkNotNull(ActorContext.current().userId) { "Staff comment on reports" }
        save(report, SignatoryComment(written, clock.nowMicros(), by), "reporting.report.commented")
    }

    /** Takes [id]'s comment off, if it has one. */
    @Transactional
    fun remove(id: ReportId) {
        val report = locked(id)
        if (report.comment != null) save(report, null, "reporting.report.comment-removed")
    }

    private fun locked(id: ReportId): Report {
        entitlements.require(ReportingFeatures.REPORTS)
        policy.require(ReportingPermissions.AUTHORISE, Purpose.CARE)
        val report =
            reports.lock(id)?.takeIf { policy.allows(ReportingPermissions.AUTHORISE, it.siteId) } ?: throw ResourceNotFound("report")
        if (!report.commentable) throw ReportNotCommentable()
        return report
    }

    private fun save(
        report: Report,
        comment: SignatoryComment?,
        action: String,
    ) {
        val at = comment?.at ?: clock.nowMicros()
        coSignings.discard(report.id, at)
        reports.comment(report.id, comment, at, report.version)
        // What it says stays on the report: the trail holds only which report and who.
        auditLog.record(AuditEntry(action, TrackReports.ENTITY, report.id.value, Purpose.CARE))
    }
}

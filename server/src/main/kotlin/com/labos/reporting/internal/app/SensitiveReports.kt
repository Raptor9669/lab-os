package com.labos.reporting.internal.app

import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.EmergencyAccess
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.RestrictedKind
import com.labos.reporting.ReportVersionId
import com.labos.reporting.internal.ReportingPermissions
import com.labos.reporting.internal.domain.Report
import com.labos.reporting.internal.domain.ReportContent
import org.springframework.stereotype.Component
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.util.UUID

/** What of a report's results a staff member saw: the report page's values, a preview, a signed version or its letterhead copy. */
internal enum class SensitiveView(
    val code: String,
    /** Whether an emergency opens it (ADR-116): seeing the results on screen, never a copy to take away. */
    val inEmergency: Boolean = false,
) {
    DETAILS("details", inEmergency = true),
    PREVIEW("preview", inEmergency = true),
    VERSION("version", inEmergency = true),
    LETTERHEAD_COPY("letterhead-copy"),
    PRINT("print"),
}

/**
 * The release policy's restricted viewing for reports with a sensitive test (plan §3.5, §4.4, §6.5;
 * ADR-079): only staff allowed to see sensitive results see their values, and every time anyone
 * does is audited.
 */
@Component
internal class SensitiveReports(
    private val policy: Policy,
    private val auditLog: AuditLog,
    private val emergencies: EmergencyAccess,
    transactionManager: PlatformTransactionManager,
) {
    private val transactions = TransactionTemplate(transactionManager)

    /** Whether [content] has a sensitive test. */
    fun isSensitive(content: ReportContent): Boolean = content.tests.any { it.version.sensitive }

    /** Whether the staff member may see the results of [report], which has a sensitive test: by their role, or in an emergency. */
    fun mayView(report: Report): Boolean = seenByRole(report) || emergencyTo(report) != null

    /**
     * Records that the staff member saw [what] of [report], a sensitive one, as [version] if a signed
     * one; throws PermissionDenied unless they may. Recorded on its own, as the read changes nothing.
     */
    fun viewed(
        report: Report,
        what: SensitiveView,
        version: ReportVersionId? = null,
    ) {
        val emergency = if (what.inEmergency && !seenByRole(report)) emergencyTo(report) else null
        if (emergency == null) policy.require(ReportingPermissions.VIEW_SENSITIVE, Purpose.CARE, report.siteId)
        transactions.executeWithoutResult {
            auditLog.record(
                AuditEntry(
                    VIEWED,
                    ENTITY,
                    report.id.value,
                    Purpose.CARE,
                    mapOf("view" to what.code, "version" to version?.value, "emergencyAccessId" to emergency),
                ),
            )
        }
    }

    private fun seenByRole(report: Report): Boolean = policy.allows(ReportingPermissions.VIEW_SENSITIVE, report.siteId)

    private fun emergencyTo(report: Report): UUID? = emergencies.openTo(RestrictedKind.REPORT, report.id.value)

    companion object {
        const val ENTITY = "reporting.report"
        const val VIEWED = "reporting.report.viewed"
    }
}

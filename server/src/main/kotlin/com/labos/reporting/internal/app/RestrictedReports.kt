package com.labos.reporting.internal.app

import com.labos.orders.Visits
import com.labos.platform.Policy
import com.labos.platform.RestrictedKind
import com.labos.platform.RestrictedRecord
import com.labos.platform.RestrictedRecords
import com.labos.reporting.ReportId
import com.labos.reporting.internal.ReportingPermissions
import com.labos.reporting.internal.db.ReportRepository
import org.springframework.stereotype.Component
import java.util.UUID

/** Reports with a sensitive test, which can be opened in an emergency (ADR-116, ADR-079). */
@Component
internal class RestrictedReports(
    private val policy: Policy,
    private val reports: ReportRepository,
    private val contents: ReportContents,
    private val sensitiveReports: SensitiveReports,
    private val visits: Visits,
) : RestrictedRecords {
    override val kind = RestrictedKind.REPORT

    override fun find(id: UUID): RestrictedRecord? {
        val report = reports.find(ReportId(id))?.takeIf { policy.allows(ReportingPermissions.VIEW, it.siteId) } ?: return null
        if (!sensitiveReports.isSensitive(contents.of(report))) return null
        val visit = checkNotNull(visits.find(report.visitId)) { "A report's visit is the lab's" }
        return RestrictedRecord(report.siteId, visit.number, policy.allows(ReportingPermissions.VIEW_SENSITIVE, report.siteId))
    }
}

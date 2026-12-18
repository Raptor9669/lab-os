package com.labos.reporting.internal.app

import com.labos.billing.VisitDues
import com.labos.orders.VisitId
import com.labos.platform.Paise
import com.labos.reporting.internal.db.DeliverySettingsRepository
import com.labos.reporting.internal.db.ReportVersionRepository
import com.labos.reporting.internal.domain.Report
import com.labos.reporting.internal.domain.ReportBeingAmended
import com.labos.reporting.internal.domain.ReportNotAuthorised
import com.labos.reporting.internal.domain.ReportVersion
import com.labos.results.TestResults
import org.springframework.stereotype.Component

/**
 * Whether the desk may release a signed report now, whether as a link or on paper (ADR-072,
 * ADR-073, ADR-082): the version in force, and what holds it for dues. For use cases that have
 * checked their own permission, inside their transaction.
 */
@Component
internal class ReleaseChecks(
    private val settings: DeliverySettingsRepository,
    private val versions: ReportVersionRepository,
    private val testResults: TestResults,
    private val dues: VisitDues,
) {
    /** [report]'s version in force; refused while it is being amended, or before it is signed. */
    fun signedVersion(report: Report): ReportVersion {
        if (report.amendment != null) throw ReportBeingAmended()
        if (!report.signed) throw ReportNotAuthorised()
        return versions.ofReport(report.id).lastOrNull() ?: throw ReportNotAuthorised()
    }

    /**
     * What is due on [visit]'s bill while the lab holds reports for dues (ADR-072); null when nothing
     * holds its report: holding is off, nothing is due, or a value is critical, which is never held.
     */
    fun heldFor(visit: VisitId): Paise? {
        if (!settings.current().holdForDues) return null
        if (testResults.ofVisit(visit).any { test -> test.values.any { it.flag?.critical == true } }) return null
        return dues.dueOn(visit).takeIf { it > Paise.ZERO }
    }
}

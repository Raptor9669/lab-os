package com.labos.reporting.internal.app

import com.labos.billing.BillStanding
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
     * What holds [visit]'s report while the lab holds reports for dues (ADR-072); null when nothing
     * does: holding is off, the bill is paid, its payer settles later (ADR-136), or a value is critical,
     * which is never held. A visit
     * that isn't billed, or whose bill was cancelled, isn't paid for, so its report is held too:
     * otherwise not billing a visit would be the way round the hold.
     */
    fun heldFor(visit: VisitId): DuesHold? {
        if (!settings.current().holdForDues) return null
        if (testResults.ofVisit(visit).any { test -> test.values.any { it.flag?.critical == true } }) return null
        return when (val standing = dues.standing(visit)) {
            BillStanding.OnCredit -> null
            BillStanding.NotBilled -> DuesHold(HoldReason.NOT_BILLED, due = null)
            BillStanding.Cancelled -> DuesHold(HoldReason.BILL_CANCELLED, due = null)
            is BillStanding.Billed -> standing.due.takeIf { it > Paise.ZERO }?.let { DuesHold(HoldReason.DUES, it) }
        }
    }
}

/** Why a report is held while the lab holds reports for dues (ADR-072). */
enum class HoldReason(
    val code: String,
) {
    /** The visit's bill has something still to pay. */
    DUES("dues"),

    /** The visit has no bill yet. */
    NOT_BILLED("not-billed"),

    /** The visit's bill was cancelled. */
    BILL_CANCELLED("bill-cancelled"),
}

/** What holds a report for dues: why, and what is [due] when the visit has a bill in force. */
data class DuesHold(
    val reason: HoldReason,
    val due: Paise?,
)

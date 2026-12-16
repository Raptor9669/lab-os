package com.labos.reporting.internal.app

import com.labos.catalog.Tests
import com.labos.orders.VisitSummary
import com.labos.orders.Visits
import com.labos.platform.ActorContext
import com.labos.platform.Entitlements
import com.labos.platform.Labs
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import com.labos.platform.RulePacks
import com.labos.platform.Sites
import com.labos.platform.StaffRegistry
import com.labos.platform.todayInIst
import com.labos.reporting.ReportId
import com.labos.reporting.internal.ReportingFeatures
import com.labos.reporting.internal.ReportingPermissions
import com.labos.reporting.internal.db.ReportRepository
import com.labos.reporting.internal.domain.Report
import com.labos.reporting.internal.domain.ReportContent
import com.labos.reporting.internal.domain.ReportModel
import com.labos.reporting.internal.domain.ReportStatus
import com.labos.reporting.internal.domain.ReportTest
import com.labos.reporting.internal.domain.SignatoryEngine
import com.labos.reporting.internal.domain.SigningEligibility
import com.labos.reporting.internal.render.ReportRenderer
import com.labos.results.TestResults
import org.springframework.stereotype.Service
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock

/** A report in the queue, with the visit it is for. */
internal data class ReportRow(
    val report: Report,
    val visit: VisitSummary,
)

/** A report's content, with whether the staff member may sign it, when they are a signatory at its site. */
internal data class ReportView(
    val content: ReportContent,
    val signing: SigningEligibility?,
)

/**
 * What staff see of reports at their sites (REQ-REPT-003, REQ-REPT-004). A report's content is read
 * afresh from the visit, its results and the site each time, never from a copy, so a draft never
 * shows a detail that has since changed. Reads check permission; rendering checks the plan too.
 */
@Service
internal class FindReports(
    private val entitlements: Entitlements,
    private val policy: Policy,
    private val labs: Labs,
    private val sites: Sites,
    private val rulePacks: RulePacks,
    private val visits: Visits,
    private val tests: Tests,
    private val testResults: TestResults,
    private val registry: StaffRegistry,
    private val reports: ReportRepository,
    private val renderer: ReportRenderer,
    private val clock: Clock,
    transactionManager: PlatformTransactionManager,
) {
    private val readOnly = TransactionTemplate(transactionManager).apply { isReadOnly = true }

    /** The reports in [status] at the staff member's sites, or those ready; longest waiting first. */
    @Transactional(readOnly = true)
    fun queue(status: ReportStatus?): List<ReportRow> {
        policy.require(ReportingPermissions.VIEW, Purpose.CARE)
        val seen = sites.all().map { it.id }.filter { policy.allows(ReportingPermissions.VIEW, it) }
        if (seen.isEmpty()) return emptyList()
        val found = reports.withStatus(listOf(status ?: ReportStatus.READY), seen, QUEUE_SIZE)
        val byId = visits.find(found.map { it.visitId }.toSet())
        return found.map { ReportRow(it, checkNotNull(byId[it.visitId]) { "A report's visit is the lab's" }) }
    }

    fun content(id: ReportId): ReportContent = checkNotNull(readOnly.execute { assemble(seen(id)) })

    /**
     * [id]'s content and, for a signatory at its site, what the signatory engine says of their
     * signing it today (REQ-REPT-006): read afresh, like the content, so a change to the registry,
     * the catalogue or the site shows at once.
     */
    fun details(id: ReportId): ReportView =
        checkNotNull(
            readOnly.execute {
                val content = assemble(seen(id))
                val signing =
                    if (policy.allows(ReportingPermissions.AUTHORISE, content.report.siteId)) {
                        val signatory = checkNotNull(ActorContext.current().userId) { "Only a person signs a report" }
                        SignatoryEngine.check(content, registry.profile(signatory), clock.todayInIst())
                    } else {
                        null
                    }
                ReportView(content, signing)
            },
        )

    /**
     * [id]'s preview: its PDF as it stands, marked on every page as no report (REQ-REPT-005). It is
     * rendered after the read's transaction ends, so no connection waits on the renderer.
     */
    fun preview(id: ReportId): ByteArray {
        entitlements.require(ReportingFeatures.REPORTS)
        return renderer.pdf(ReportModel.of(content(id), preview = true))
    }

    private fun seen(id: ReportId): Report {
        policy.require(ReportingPermissions.VIEW, Purpose.CARE)
        return reports.find(id)?.takeIf { policy.allows(ReportingPermissions.VIEW, it.siteId) } ?: throw ResourceNotFound("report")
    }

    private fun assemble(report: Report): ReportContent {
        val visit = checkNotNull(visits.find(report.visitId)) { "A report's visit is the lab's" }
        val results = testResults.ofVisit(report.visitId).associateBy { it.orderItemId }
        val versionIds = visit.items.map { it.testVersionId }.toSet()
        val versions = tests.versions(versionIds)
        val tubes = tests.tubes(versionIds)
        return ReportContent(
            report = report,
            lab = labs.current(),
            site = checkNotNull(sites.find(report.siteId)) { "A report's site is the lab's" },
            rules = rulePacks.forSite(report.siteId),
            visit = visit,
            tests =
                visit.items.sortedBy { it.line }.map { item ->
                    ReportTest(
                        item = item,
                        version = checkNotNull(versions[item.testVersionId]) { "An ordered test's version is the lab's" },
                        tube = checkNotNull(tubes[item.testVersionId]) { "An ordered test's version has a tube" },
                        result = results[item.id],
                    )
                },
        )
    }

    private companion object {
        const val QUEUE_SIZE = 200
    }
}

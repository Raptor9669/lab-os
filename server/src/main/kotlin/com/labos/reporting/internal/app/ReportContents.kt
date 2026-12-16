package com.labos.reporting.internal.app

import com.labos.catalog.Tests
import com.labos.orders.Visits
import com.labos.platform.Labs
import com.labos.platform.RulePacks
import com.labos.platform.Sites
import com.labos.reporting.internal.domain.Report
import com.labos.reporting.internal.domain.ReportContent
import com.labos.reporting.internal.domain.ReportModel
import com.labos.reporting.internal.domain.ReportTest
import com.labos.results.TestResults
import org.erdtman.jcs.JsonCanonicalizer
import org.springframework.stereotype.Component
import org.springframework.transaction.support.TransactionSynchronizationManager
import tools.jackson.databind.json.JsonMapper
import java.security.MessageDigest

/**
 * Gathers what a report shows from the modules that hold it (ADR-046), afresh each time, so it never
 * shows details that have since changed. Use cases call it inside their own read, having checked
 * their own permissions first.
 */
@Component
internal class ReportContents(
    private val labs: Labs,
    private val sites: Sites,
    private val rulePacks: RulePacks,
    private val visits: Visits,
    private val tests: Tests,
    private val testResults: TestResults,
    private val mapper: JsonMapper,
) {
    fun of(report: Report): ReportContent {
        check(TransactionSynchronizationManager.isActualTransactionActive()) { "A report's content is read in one transaction" }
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

    /**
     * SHA-256 of what [content] prints, as RFC 8785 canonical JSON of its unsigned model (ADR-048):
     * it is the same whenever the report would print the same, so signing can tell that nothing
     * changed between the batch being made and its signatures coming back.
     */
    fun hash(content: ReportContent): ByteArray {
        val json = mapper.writeValueAsString(ReportModel.of(content, preview = false))
        return MessageDigest.getInstance("SHA-256").digest(JsonCanonicalizer(json).encodedUTF8)
    }
}

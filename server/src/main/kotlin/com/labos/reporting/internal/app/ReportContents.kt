package com.labos.reporting.internal.app

import com.labos.catalog.Tests
import com.labos.identity.Patients
import com.labos.orders.Visits
import com.labos.platform.Labs
import com.labos.platform.RulePacks
import com.labos.platform.Sites
import com.labos.platform.todayInIst
import com.labos.quality.Accreditations
import com.labos.reporting.internal.db.ReportSettingsRepository
import com.labos.reporting.internal.db.ReportVersionRepository
import com.labos.reporting.internal.domain.PreviousVersion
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
import java.time.Clock

/**
 * Gathers what a report shows from the modules that hold it (ADR-046), afresh each time, so it never
 * shows details that have since changed; with the patient's earlier results of each test when the
 * lab shows them, from all of the person's records (ADR-059, ADR-075), and what the site's NABL
 * accreditation lets it claim (ADR-084). Use cases call it inside their own read, having checked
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
    private val patients: Patients,
    private val reportSettings: ReportSettingsRepository,
    private val signedVersions: ReportVersionRepository,
    private val accreditations: Accreditations,
    private val mapper: JsonMapper,
    private val clock: Clock,
) {
    /** [report]'s content, with up to [earlierResults] earlier results of each test; as many as the lab shows unless given. */
    fun of(
        report: Report,
        earlierResults: Int? = null,
    ): ReportContent {
        check(TransactionSynchronizationManager.isActualTransactionActive()) { "A report's content is read in one transaction" }
        val visit = checkNotNull(visits.find(report.visitId)) { "A report's visit is the lab's" }
        val results = testResults.ofVisit(report.visitId).associateBy { it.orderItemId }
        val versionIds = visit.items.map { it.testVersionId }.toSet()
        val versions = tests.versions(versionIds)
        val tubes = tests.tubes(versionIds)
        val settings = reportSettings.current()
        val earlierCount = earlierResults ?: settings.earlierResults
        val records = if (earlierCount == 0) null else patients.records(visit.patientId)
        return ReportContent(
            report = report,
            lab = labs.current(),
            site = checkNotNull(sites.find(report.siteId)) { "A report's site is the lab's" },
            rules = rulePacks.forSite(report.siteId),
            visit = visit,
            settings = settings,
            previous =
                signedVersions.ofReport(report.id).lastOrNull()?.let { PreviousVersion(it.number, it.status, it.amendmentReason) },
            // What a signed version claims is what was true on the day it was signed (ADR-084).
            accreditation = accreditations.forReport(report.siteId, clock.todayInIst()),
            tests =
                visit.items.sortedBy { it.line }.map { item ->
                    val version = checkNotNull(versions[item.testVersionId]) { "An ordered test's version is the lab's" }
                    val result = results[item.id]
                    ReportTest(
                        item = item,
                        version = version,
                        tube = checkNotNull(tubes[item.testVersionId]) { "An ordered test's version has a tube" },
                        result = result,
                        earlier =
                            if (records == null || result?.validated != true) {
                                emptyList()
                            } else {
                                testResults.earlier(records.all, version.testId, result.collectedAt, earlierCount)
                            },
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

    /**
     * SHA-256 of the lab's report settings [content] was gathered with, as RFC 8785 canonical JSON
     * (implementation guide §10.2): a signed version keeps it, to explain later what it printed.
     */
    fun configurationHash(content: ReportContent): ByteArray {
        val settings = content.settings
        val configuration =
            mapOf("earlierResults" to settings.earlierResults, "departments" to settings.departments.code) +
                listOfNotNull(ReportModel.Appearance.of(settings.appearance)?.let { "appearance" to it })
        val json = mapper.writeValueAsString(configuration)
        return MessageDigest.getInstance("SHA-256").digest(JsonCanonicalizer(json).encodedUTF8)
    }
}

package com.labos.results.internal.app

import com.labos.catalog.TestVersionDetails
import com.labos.catalog.TestVersionId
import com.labos.catalog.Tests
import com.labos.orders.VisitSummary
import com.labos.orders.Visits
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.Department
import com.labos.platform.EmergencyAccess
import com.labos.platform.Listing
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import com.labos.platform.RestrictedKind
import com.labos.platform.SiteId
import com.labos.platform.Sites
import com.labos.quality.QcStanding
import com.labos.results.TestResultId
import com.labos.results.internal.ResultsPermissions
import com.labos.results.internal.db.TestResultRepository
import com.labos.results.internal.domain.TestResult
import com.labos.results.internal.domain.TestResultStatus
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/**
 * A test result as the bench sees it: with the visit it is for, the version of the test it is read by,
 * and what QC says of it (REQ-RSLT-015).
 */
internal data class TestResultRecord(
    val test: TestResult,
    val visit: VisitSummary,
    val version: TestVersionDetails,
    val qc: QcStanding = QcStanding.GOOD,
)

/**
 * What the bench sees of results at their sites (REQ-RSLT-007). Reads check permission only, but the
 * values of a sensitive test are seen only by staff allowed to see them, and each time is audited
 * (plan §6.5, ADR-079).
 */
@Service
internal class FindResults(
    private val policy: Policy,
    private val sites: Sites,
    private val visits: Visits,
    private val tests: Tests,
    private val readingVersions: ReadingVersions,
    private val qcHolds: QcHolds,
    private val results: TestResultRepository,
    private val auditLog: AuditLog,
    private val emergencies: EmergencyAccess,
) {
    /**
     * The tests in [status] at the staff member's sites, or those in process and to validate; oldest
     * accepted first. Only [sampleId]'s when given, so a sample is found however long the worklist, and
     * only [department]'s, so each bench sees its own (ADR-147).
     */
    @Transactional(readOnly = true)
    fun worklist(
        status: TestResultStatus?,
        sampleId: String? = null,
        department: Department? = null,
    ): Listing<TestResultRecord> {
        policy.require(ResultsPermissions.VIEW, Purpose.CARE)
        val seen = sites.all().map { it.id }.filter { policy.allows(ResultsPermissions.VIEW, it) }
        if (seen.isEmpty()) return Listing.none()
        val statuses = status?.let(::listOf) ?: listOf(TestResultStatus.IN_PROCESS, TestResultStatus.TO_VALIDATE)
        val versions = department?.let { versionsOf(it, statuses, seen) }
        return Listing.first(WORKLIST_SIZE) { results.withStatus(statuses, seen, it, sampleId, versions) }.map(::records)
    }

    /** The versions of [department]'s tests among those on the worklist: the catalogue knows a version's department. */
    private fun versionsOf(
        department: Department,
        statuses: List<TestResultStatus>,
        sites: List<SiteId>,
    ): Set<TestVersionId> =
        tests
            .versions(results.versionsWithStatus(statuses, sites))
            .filterValues { it.department == department }
            .keys

    /** [id] with its values; a sensitive test's only for staff allowed to see them, by their role or in an
     * emergency (ADR-116), and its opening audited. */
    @Transactional
    fun testResult(id: TestResultId): TestResultRecord {
        policy.require(ResultsPermissions.VIEW, Purpose.CARE)
        val test = results.find(id)?.takeIf { policy.allows(ResultsPermissions.VIEW, it.siteId) } ?: throw ResourceNotFound("test-result")
        val record = records(listOf(test)).single()
        if (record.version.sensitive) {
            val byRole = policy.allows(ResultsPermissions.VIEW_SENSITIVE, test.siteId)
            val emergency = if (byRole) null else emergencies.openTo(RestrictedKind.TEST_RESULT, test.id.value)
            if (emergency == null) policy.require(ResultsPermissions.VIEW_SENSITIVE, Purpose.CARE, test.siteId)
            auditLog.record(
                AuditEntry(VIEWED, TestResultIntake.ENTITY, test.id.value, Purpose.CARE, mapOf("emergencyAccessId" to emergency)),
            )
        }
        return record
    }

    /** [found], each with its visit and version, read in one go each. */
    fun records(found: List<TestResult>): List<TestResultRecord> {
        if (found.isEmpty()) return emptyList()
        val visitsById = visits.find(found.map { it.visitId }.toSet())
        val versions = tests.versions(found.map { it.testVersionId }.toSet())
        val qc = qcHolds.of(found.filter { it.status != TestResultStatus.VALIDATED }, versions)
        val reading = readingVersions.of(found)
        return found.map { test ->
            TestResultRecord(
                test,
                checkNotNull(visitsById[test.visitId]) { "A test result's visit is the lab's" },
                reading.getValue(test.id),
                qc = qc[test.id] ?: QcStanding.GOOD,
            )
        }
    }

    private companion object {
        const val WORKLIST_SIZE = 200
        const val VIEWED = "results.test-result.viewed"
    }
}

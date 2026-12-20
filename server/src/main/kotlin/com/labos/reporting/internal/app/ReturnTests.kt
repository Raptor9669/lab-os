package com.labos.reporting.internal.app

import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.Entitlements
import com.labos.platform.FieldError
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import com.labos.reporting.ReportId
import com.labos.reporting.internal.ReportingFeatures
import com.labos.reporting.internal.ReportingPermissions
import com.labos.reporting.internal.db.ReportRepository
import com.labos.reporting.internal.domain.Amendment
import com.labos.reporting.internal.domain.InvalidTestReturn
import com.labos.reporting.internal.domain.ReportSigned
import com.labos.results.ResultReopening
import com.labos.results.TestResultId
import com.labos.results.TestResults
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/**
 * Sending a report's validated tests back to the bench before it is signed (ADR-101): staff who
 * validate or sign name the tests and why. Under the report's lock the tests are reopened and the
 * report counted again, so one that was ready is a draft at once, and a signing under way for it
 * fails as a report changed since it was prepared. A report with a signed version is amended instead.
 */
@Service
internal class ReturnTests(
    private val entitlements: Entitlements,
    private val policy: Policy,
    private val reports: ReportRepository,
    private val testResults: TestResults,
    private val reopening: ResultReopening,
    private val track: TrackReports,
    private val auditLog: AuditLog,
) {
    /** Sends [tests] of report [id] back to the bench, for [reason]. */
    @Transactional
    fun sendBack(
        id: ReportId,
        tests: List<TestResultId>,
        reason: String,
    ) {
        entitlements.require(ReportingFeatures.REPORTS)
        policy.require(ReportingPermissions.RETURN_TESTS, Purpose.CARE)
        val report =
            reports.lock(id)?.takeIf { policy.allows(ReportingPermissions.RETURN_TESTS, it.siteId) } ?: throw ResourceNotFound("report")
        if (!report.testsReturnable) throw ReportSigned()
        val validated = testResults.ofVisit(report.visitId).filter { it.validated }.map { it.id }.toSet()
        val cleaned = reason.trim()
        val errors =
            buildList {
                when {
                    cleaned.isEmpty() -> add(FieldError(REASON, "Required"))
                    cleaned.length > Amendment.MAX_REASON -> add(FieldError(REASON, "Size"))
                }
                when {
                    tests.isEmpty() -> add(FieldError(TESTS, "Required"))
                    tests.toSet().size != tests.size -> add(FieldError(TESTS, "Duplicate"))
                    !validated.containsAll(tests) -> add(FieldError(TESTS, "NotOnReport"))
                }
            }
        if (errors.isNotEmpty()) throw InvalidTestReturn(errors)

        reopening.reopen(tests, cleaned)
        track.validated(report.visitId)
        auditLog.record(
            AuditEntry(
                "reporting.report.tests-returned",
                TrackReports.ENTITY,
                id.value,
                Purpose.CARE,
                // The reason stays with each test's reopening: the trail holds IDs.
                mapOf("returned" to tests.size),
            ),
        )
    }

    private companion object {
        const val REASON = "reason"
        const val TESTS = "testResultIds"
    }
}

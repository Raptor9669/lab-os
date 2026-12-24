package com.labos.results.internal.app

import com.labos.catalog.TestVersionDetails
import com.labos.catalog.TestVersionId
import com.labos.catalog.Tests
import com.labos.orders.OrderItems
import com.labos.platform.ActorContext
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.Entitlements
import com.labos.platform.FieldError
import com.labos.platform.Ids
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import com.labos.platform.StaleVersion
import com.labos.platform.TenantContext
import com.labos.platform.nowMicros
import com.labos.quality.QcStanding
import com.labos.results.TestResultId
import com.labos.results.events.ResultValidated
import com.labos.results.internal.ResultsFeatures
import com.labos.results.internal.ResultsPermissions
import com.labos.results.internal.db.TestResultRepository
import com.labos.results.internal.domain.InvalidBatch
import com.labos.results.internal.domain.QcGateClosed
import com.labos.results.internal.domain.QcMissing
import com.labos.results.internal.domain.ReviewNeeded
import com.labos.results.internal.domain.TestResult
import com.labos.results.internal.domain.TestResultStatus
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/** A test result to validate, at the version the technologist saw. */
internal data class SeenTestResult(
    val id: TestResultId,
    val version: Int,
)

/**
 * Technical validation (plan §3.5, REQ-RSLT-005, REQ-RSLT-006): one test, once every parameter has a
 * value in the test's unit, at the version the technologist saw; or a batch, all or none, of tests
 * whose every value is normal and unflagged. Validating a validated test changes nothing. No test
 * is validated while the QC gate holds it (REQ-RSLT-015, ADR-083), and one validated without QC that
 * passed in time says so in the audit trail (ADR-145).
 */
@Service
internal class ValidateResults(
    private val entitlements: Entitlements,
    private val policy: Policy,
    private val results: TestResultRepository,
    private val tests: Tests,
    private val qcHolds: QcHolds,
    private val orderItems: OrderItems,
    private val reflexes: ReflexProposals,
    private val auditLog: AuditLog,
    private val events: ApplicationEventPublisher,
    private val clock: Clock,
) {
    @Transactional
    fun validate(seen: SeenTestResult): TestResult {
        entitlements.require(ResultsFeatures.RESULTS)
        policy.require(ResultsPermissions.VALIDATE, Purpose.CARE)
        val test =
            results.lockAndFind(seen.id)?.takeIf { policy.allows(ResultsPermissions.VALIDATE, it.siteId) }
                ?: throw ResourceNotFound("test-result")
        if (test.status == TestResultStatus.VALIDATED) return test
        test.checkOpen()
        if (test.version != seen.version) throw StaleVersion()
        test.checkValidatable()
        val released = releasable(listOf(test))
        validated(test, released, batch = false)
        return checkNotNull(results.find(test.id))
    }

    @Transactional
    fun validateAll(seen: List<SeenTestResult>): List<TestResult> {
        entitlements.require(ResultsFeatures.RESULTS)
        policy.require(ResultsPermissions.VALIDATE, Purpose.CARE)
        checkBatch(seen)
        val locked = results.lockAndFindAll(seen.map { it.id })
        val batch =
            seen.map { item ->
                val test =
                    locked[item.id]?.takeIf { policy.allows(ResultsPermissions.VALIDATE, it.siteId) }
                        ?: throw ResourceNotFound("test-result")
                if (test.status != TestResultStatus.VALIDATED) {
                    test.checkOpen()
                    if (test.version != item.version) throw StaleVersion()
                    test.checkValidatable()
                    if (test.needsReview) throw ReviewNeeded()
                }
                test
            }
        val validating = batch.filter { it.status != TestResultStatus.VALIDATED }
        val released = releasable(validating)
        validating.forEach { validated(it, released, batch = true) }
        val now = results.findAll(seen.map { it.id })
        return seen.map { now.getValue(it.id) }
    }

    private fun validated(
        test: TestResult,
        released: Released,
        batch: Boolean,
    ) {
        val at = clock.nowMicros()
        results.validate(test.id, at, checkNotNull(ActorContext.current().userId) { "Staff validate results" }, test.version)
        auditLog.record(
            AuditEntry(
                "results.test-result.validated",
                TestResultIntake.ENTITY,
                test.id.value,
                Purpose.CARE,
                detail = mapOf("batch" to batch, "qcMissing" to (released.qc[test.id] == QcStanding.MISSING)),
            ),
        )
        orderItems.technicallyValidated(listOf(test.orderItemId))
        reflexes.validated(test, released.versions.getValue(test.testVersionId), at)
        events.publishEvent(
            ResultValidated(Ids.new(), TenantContext.current(), at, test.id, test.orderItemId, test.specimenId, test.visitId),
        )
    }

    /** The versions of tests the QC gate lets through, and what QC says of each test. */
    private class Released(
        val versions: Map<TestVersionId, TestVersionDetails>,
        val qc: Map<TestResultId, QcStanding>,
    )

    /** [validating] with their versions, refused when the QC gate holds any of them. */
    private fun releasable(validating: List<TestResult>): Released {
        if (validating.isEmpty()) return Released(emptyMap(), emptyMap())
        val versions = tests.versions(validating.map { it.testVersionId }.toSet())
        val qc = qcHolds.of(validating, versions)
        if (qc.containsValue(QcStanding.FAILED)) throw QcGateClosed()
        if (qc.containsValue(QcStanding.MISSING_HELD)) throw QcMissing()
        return Released(versions, qc)
    }

    private fun checkBatch(seen: List<SeenTestResult>) {
        val errors =
            buildList {
                if (seen.isEmpty() || seen.size > MAX_BATCH) add(FieldError("items", "Size"))
                if (seen.map { it.id }.toSet().size != seen.size) add(FieldError("items", "Duplicate"))
            }
        if (errors.isNotEmpty()) throw InvalidBatch(errors)
    }

    companion object {
        /** The most tests validated together (ADR-044). */
        const val MAX_BATCH = 100
    }
}

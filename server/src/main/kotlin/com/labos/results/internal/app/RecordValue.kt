package com.labos.results.internal.app

import com.labos.catalog.Tests
import com.labos.platform.ActorContext
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.Entitlements
import com.labos.platform.Ids
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import com.labos.platform.StaleVersion
import com.labos.platform.TenantContext
import com.labos.platform.nowMicros
import com.labos.results.TestResultId
import com.labos.results.events.ResultRecorded
import com.labos.results.internal.ResultsFeatures
import com.labos.results.internal.ResultsPermissions
import com.labos.results.internal.db.TestResultRepository
import com.labos.results.internal.domain.ResultRules
import com.labos.results.internal.domain.Revision
import com.labos.results.internal.domain.TestResult
import com.labos.results.internal.domain.TestResultStatus
import com.labos.results.internal.domain.TestValidated
import com.labos.results.internal.domain.ValueSource
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/**
 * A technologist enters a parameter's value by hand, in the parameter's unit (REQ-RSLT-002): a new
 * revision, with a reason when it replaces a value, reported and flagged as an analyzer's would be.
 */
@Service
internal class RecordValue(
    private val entitlements: Entitlements,
    private val policy: Policy,
    private val tests: Tests,
    private val results: TestResultRepository,
    private val auditLog: AuditLog,
    private val events: ApplicationEventPublisher,
    private val clock: Clock,
) {
    @Transactional
    fun record(
        id: TestResultId,
        parameterCode: String,
        expectedVersion: Int,
        entered: String,
        reason: String?,
    ): TestResult {
        entitlements.require(ResultsFeatures.RESULTS)
        policy.require(ResultsPermissions.RECORD, Purpose.CARE)
        val test =
            results.lockAndFind(id)?.takeIf { policy.allows(ResultsPermissions.RECORD, it.siteId) }
                ?: throw ResourceNotFound("test-result")
        val parameter = test.parameters.firstOrNull { it.code == parameterCode } ?: throw ResourceNotFound("parameter")
        if (test.status == TestResultStatus.VALIDATED) throw TestValidated()
        if (test.version != expectedVersion) throw StaleVersion()
        val (value, why) = ResultRules.checkEntry(entered, reason, replaces = parameter.current != null)
        val version = checkNotNull(tests.versions(listOf(test.testVersionId))[test.testVersionId]) { "A test result's version exists" }
        val revision =
            Revision(
                number = parameter.revisions.size + 1,
                value = value,
                evaluation =
                    ResultRules.evaluate(
                        value,
                        version.parameters.first {
                            it.code == parameter.code
                        },
                        test.patientSex,
                        test.ageDays,
                    ),
                source = ValueSource.MANUAL,
                analyzer = null,
                reason = why,
                recordedAt = clock.nowMicros(),
                recordedBy = checkNotNull(ActorContext.current().userId) { "Staff enter values" },
            )
        results.addRevision(parameter.id, revision)
        val values = test.parameters.count { it.current != null || it.id == parameter.id }
        results.updateStatus(test.id, test.statusWith(values), test.version)
        auditLog.record(
            AuditEntry(
                "results.result.entered",
                TestResultIntake.ENTITY,
                test.id.value,
                Purpose.CARE,
                detail = mapOf("result" to parameter.id, "revision" to revision.number, "source" to revision.source),
            ),
        )
        events.publishEvent(
            ResultRecorded(
                Ids.new(),
                TenantContext.current(),
                revision.recordedAt,
                test.id,
                test.orderItemId,
                parameter.code,
                revision.number,
            ),
        )
        return checkNotNull(results.find(id))
    }
}

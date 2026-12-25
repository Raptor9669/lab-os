package com.labos.results.internal.app

import com.labos.catalog.TestVersionDetails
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
import com.labos.results.TestResultId
import com.labos.results.events.ResultRecorded
import com.labos.results.internal.ResultsFeatures
import com.labos.results.internal.ResultsPermissions
import com.labos.results.internal.db.TestResultRepository
import com.labos.results.internal.domain.InvalidValue
import com.labos.results.internal.domain.NotMeasurable
import com.labos.results.internal.domain.ParameterResult
import com.labos.results.internal.domain.RecordedValue
import com.labos.results.internal.domain.ResultRules
import com.labos.results.internal.domain.Revision
import com.labos.results.internal.domain.RevisionKind
import com.labos.results.internal.domain.TestResult
import com.labos.results.internal.domain.TestResultStatus
import com.labos.results.internal.domain.ValueSource
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/** A value as staff enter it: its kind, and a dilution's factor (ADR-069); or why there is none (ADR-144). */
internal data class ValueEntry(
    val value: String?,
    val reason: String?,
    val kind: RevisionKind = RevisionKind.ENTRY,
    val dilutionFactor: Int? = null,
    val notMeasurable: NotMeasurable? = null,
)

/**
 * A technologist enters a parameter's value by hand, in the parameter's unit (REQ-RSLT-002): a new
 * revision, with a reason when it replaces a value, reported and flagged as an analyzer's would be;
 * a rerun, or a dilution reported as its reading times its factor (REQ-RSLT-011); or, when the
 * parameter can't be measured on the sample, why not (REQ-RSLT-032).
 */
@Service
internal class RecordValue(
    private val entitlements: Entitlements,
    private val policy: Policy,
    private val readingVersions: ReadingVersions,
    private val results: TestResultRepository,
    private val criticalAlerts: CriticalAlertTracker,
    private val deltaChecks: DeltaChecks,
    private val calculations: Calculations,
    private val orderItems: OrderItems,
    private val auditLog: AuditLog,
    private val events: ApplicationEventPublisher,
    private val clock: Clock,
) {
    @Transactional
    fun record(
        id: TestResultId,
        parameterCode: String,
        expectedVersion: Int,
        entry: ValueEntry,
    ): TestResult {
        entitlements.require(ResultsFeatures.RESULTS)
        policy.require(ResultsPermissions.RECORD, Purpose.CARE)
        val test =
            results.lockAndFind(id)?.takeIf { policy.allows(ResultsPermissions.RECORD, it.siteId) }
                ?: throw ResourceNotFound("test-result")
        val parameter = test.parameters.firstOrNull { it.code == parameterCode } ?: throw ResourceNotFound("parameter")
        test.checkOpen()
        if (test.version != expectedVersion) throw StaleVersion()
        val version = readingVersions.of(test)
        val revision = revisionOf(test, version, parameter, entry)
        results.addRevision(parameter.id, revision)
        auditLog.record(
            AuditEntry(
                "results.result.entered",
                TestResultIntake.ENTITY,
                test.id.value,
                Purpose.CARE,
                detail =
                    mapOf(
                        "result" to parameter.id,
                        "revision" to revision.number,
                        "source" to revision.source,
                        "kind" to revision.kind,
                    ),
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
        val recorded = listOf(RecordedValue(parameter, revision)) + calculations.recalculate(test, version, parameter, revision)
        criticalAlerts.recorded(test, recorded)
        val given = recorded.map { it.parameter.id }.toSet()
        val values = test.parameters.count { it.current != null || it.id in given }
        val status = test.statusWith(values)
        results.updateStatus(test.id, status, test.version)
        if (status == TestResultStatus.TO_VALIDATE) orderItems.resulted(listOf(test.orderItemId))
        return checkNotNull(results.find(id))
    }

    /**
     * [entry] checked as the next revision of [parameter]: a dilution reported as its reading times
     * its factor, flagged against the range and checked against the patient's last value.
     */
    private fun revisionOf(
        test: TestResult,
        version: TestVersionDetails,
        parameter: ParameterResult,
        entry: ValueEntry,
    ): Revision {
        val definition = version.parameters.first { it.code == parameter.code }
        entry.notMeasurable?.let { return notMeasurable(parameter, definition, entry, it) }
        val (value, why) =
            ResultRules.checkEntry(
                entry.value.orEmpty(),
                entry.reason,
                parameter.current != null,
                definition,
                entry.kind,
                entry.dilutionFactor,
            )
        val factor = entry.dilutionFactor.takeIf { entry.kind == RevisionKind.DILUTION }
        val measured = factor?.let { ResultRules.diluted(value, it) } ?: value
        val evaluation = ResultRules.evaluate(measured, definition, test.patient).also(ResultRules::checkPossible)
        return Revision(
            number = parameter.revisions.size + 1,
            value = value,
            evaluation = evaluation,
            source = ValueSource.MANUAL,
            analyzer = null,
            reason = parameter.reasonFor(why),
            recordedAt = clock.nowMicros(),
            recordedBy = checkNotNull(ActorContext.current().userId) { "Staff enter values" },
            kind = entry.kind,
            dilutionFactor = factor,
            delta = deltaChecks.check(test, definition, evaluation),
        )
    }

    /** [parameter] said by staff to be not measurable for [why], with no value beside it. */
    private fun notMeasurable(
        parameter: ParameterResult,
        definition: TestVersionDetails.Parameter,
        entry: ValueEntry,
        why: NotMeasurable,
    ): Revision {
        if (entry.value != null || entry.kind != RevisionKind.ENTRY || entry.dilutionFactor != null) {
            throw InvalidValue(listOf(FieldError("notMeasurable", "NotAlone")))
        }
        val (evaluation, reason) = ResultRules.notMeasurable(why, entry.reason, parameter.current != null, definition)
        return Revision(
            number = parameter.revisions.size + 1,
            value = evaluation.reported,
            evaluation = evaluation,
            source = ValueSource.MANUAL,
            analyzer = null,
            reason = parameter.reasonFor(reason),
            recordedAt = clock.nowMicros(),
            recordedBy = checkNotNull(ActorContext.current().userId) { "Staff enter values" },
            notMeasurable = why,
        )
    }
}

package com.labos.results.internal.app

import com.labos.instruments.InstrumentResults
import com.labos.orders.OrderItems
import com.labos.platform.ActorContext
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.Entitlements
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import com.labos.platform.StaleVersion
import com.labos.platform.nowMicros
import com.labos.results.TestResultId
import com.labos.results.internal.ResultsFeatures
import com.labos.results.internal.ResultsPermissions
import com.labos.results.internal.db.TestResultRepository
import com.labos.results.internal.domain.NothingToWithdraw
import com.labos.results.internal.domain.RecordedValue
import com.labos.results.internal.domain.ResultRules
import com.labos.results.internal.domain.TestResult
import com.labos.results.internal.domain.TestResultStatus
import com.labos.results.internal.domain.Withdrawal
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/**
 * Withdraws every value of a test that turned out to be another sample's (REQ-RSLT-033, ADR-144),
 * before it is validated: the values stay in the test's history, marked, the test waits for its own,
 * and those an analyzer sent go back to the unmatched queue, to be given to the sample they belong to.
 */
@Service
internal class WithdrawValues(
    private val entitlements: Entitlements,
    private val policy: Policy,
    private val results: TestResultRepository,
    private val criticalAlerts: CriticalAlertTracker,
    private val instrumentResults: InstrumentResults,
    private val orderItems: OrderItems,
    private val auditLog: AuditLog,
    private val clock: Clock,
) {
    @Transactional
    fun withdraw(
        id: TestResultId,
        expectedVersion: Int,
        reason: String,
    ): TestResult {
        entitlements.require(ResultsFeatures.RESULTS)
        policy.require(ResultsPermissions.RECORD, Purpose.CARE)
        val kept = ResultRules.withdrawalReason(reason)
        val test =
            results.lockAndFind(id)?.takeIf { policy.allows(ResultsPermissions.RECORD, it.siteId) }
                ?: throw ResourceNotFound("test-result")
        test.checkOpen()
        if (test.version != expectedVersion) throw StaleVersion()
        val values = test.parameters.mapNotNull { parameter -> parameter.current?.let { RecordedValue(parameter, it) } }
        if (values.isEmpty()) throw NothingToWithdraw()
        val sent = test.parameters.flatMap { it.revisions }.filter { it.withdrawal == null }.mapNotNull { it.analyzer?.instrumentResultId }
        val by = checkNotNull(ActorContext.current().userId) { "Staff withdraw values" }
        val withdrawal = Withdrawal(kept, clock.nowMicros(), by)
        results.withdraw(test.id, withdrawal)
        criticalAlerts.withdrawn(test, values, withdrawal.at)
        instrumentResults.takeBack(sent.toSet())
        results.updateStatus(test.id, TestResultStatus.IN_PROCESS, test.version)
        orderItems.valuesWithdrawn(listOf(test.orderItemId))
        auditLog.record(
            AuditEntry(
                "results.test-result.values-withdrawn",
                TestResultIntake.ENTITY,
                test.id.value,
                Purpose.CARE,
                // The reason stays with the values: the trail holds IDs.
                detail = mapOf("values" to values.size, "analyzerResults" to sent.toSet().size),
            ),
        )
        return checkNotNull(results.find(id))
    }
}

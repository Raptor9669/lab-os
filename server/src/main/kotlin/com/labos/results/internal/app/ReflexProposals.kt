package com.labos.results.internal.app

import com.labos.catalog.TestVersionDetails
import com.labos.catalog.Tests
import com.labos.orders.AddedTests
import com.labos.platform.ActorContext
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.Ids
import com.labos.platform.Purpose
import com.labos.platform.nowMicros
import com.labos.results.TestResultId
import com.labos.results.internal.db.ReflexOrderRepository
import com.labos.results.internal.domain.ReflexOrder
import com.labos.results.internal.domain.ReflexOrderId
import com.labos.results.internal.domain.ReflexStatus
import com.labos.results.internal.domain.ResultRules
import com.labos.results.internal.domain.TestResult
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.Instant

/**
 * Reads the reflex rules of a test's version against its values as it is validated (REQ-RSLT-027,
 * ADR-112), and proposes the tests they call for, unless the visit was ordered them already. Nothing
 * is ordered until a signatory approves it. A value sent back to the bench takes its proposals back.
 */
@Component
internal class ReflexProposals(
    private val reflexes: ReflexOrderRepository,
    private val tests: Tests,
    private val addedTests: AddedTests,
    private val auditLog: AuditLog,
    private val clock: Clock,
) {
    /** Proposes the tests the values of [test], validated [at], call for by [version]'s rules. */
    fun validated(
        test: TestResult,
        version: TestVersionDetails,
        at: Instant,
    ) {
        val definitions = version.parameters.associateBy { it.code }
        val called =
            test.parameters.flatMap { parameter ->
                val definition = definitions.getValue(parameter.code)
                val value = checkNotNull(parameter.current) { "A validated test has its values" }
                definition.reflexes
                    .filter { ResultRules.callsFor(it, value.evaluation, definition.decimals) }
                    .map { rule -> Triple(parameter, value, rule.test) }
            }
        if (called.isEmpty()) return
        // A test retired since the rule was approved can't be ordered, so it isn't proposed.
        val orderable = tests.orderable(called.map { it.third }.toSet()).keys
        called
            .filter { it.third in orderable && !addedTests.ordered(test.visitId, it.third) }
            .forEach { (parameter, value, wanted) ->
                val reflex =
                    ReflexOrder(
                        id = ReflexOrderId(Ids.new()),
                        testResultId = test.id,
                        resultId = parameter.id,
                        revision = value.number,
                        siteId = test.siteId,
                        visitId = test.visitId,
                        parameterCode = parameter.code,
                        testId = wanted,
                        status = ReflexStatus.PROPOSED,
                        proposedAt = at,
                    )
                if (reflexes.propose(reflex)) record("results.reflex-order.proposed", reflex)
            }
    }

    /** Takes back what [tests] called for and nobody decided on yet, as they leave validation. */
    fun withdraw(tests: Collection<TestResultId>) {
        val now = clock.nowMicros()
        reflexes.lockWaitingOf(tests).forEach { waiting ->
            val withdrawn = waiting.withdrawn(ActorContext.current().userId, now)
            reflexes.decide(withdrawn)
            record("results.reflex-order.withdrawn", withdrawn)
        }
    }

    fun record(
        action: String,
        reflex: ReflexOrder,
    ) {
        auditLog.record(
            AuditEntry(
                action,
                "results.reflex-order",
                reflex.id.value,
                Purpose.CARE,
                // A decline's reason stays with it: the trail holds IDs.
                detail =
                    mapOf(
                        "testResult" to reflex.testResultId.value,
                        "test" to reflex.testId.value,
                        "orderItem" to reflex.orderItemId?.value,
                    ),
            ),
        )
    }
}

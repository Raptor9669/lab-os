package com.labos.results.internal.app

import com.labos.orders.OrderItems
import com.labos.platform.ActorContext
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.Purpose
import com.labos.platform.nowMicros
import com.labos.results.ResultReopening
import com.labos.results.TestResultId
import com.labos.results.internal.db.TestResultRepository
import com.labos.results.internal.domain.TestReopening
import com.labos.results.internal.domain.TestResultStatus
import org.springframework.stereotype.Component
import java.time.Clock

/**
 * Reopens validated tests, before their report is signed (ADR-101) or for its amendment (ADR-073):
 * each goes back to waiting for validation with its values, so the bench replaces those that were
 * wrong, with a reason, and validates it again. Each reopening keeps why, who asked, and who had
 * validated the test, and the test's screen shows it.
 */
@Component
internal class ReopenResults(
    private val results: TestResultRepository,
    private val orderItems: OrderItems,
    private val reread: RereadResults,
    private val reflexes: ReflexProposals,
    private val auditLog: AuditLog,
    private val clock: Clock,
) : ResultReopening {
    override fun reopen(
        tests: Collection<TestResultId>,
        reason: String,
    ) {
        val validated = results.lockAndFindAll(tests).values.filter { it.status == TestResultStatus.VALIDATED }.sortedBy { it.id.value }
        val by = checkNotNull(ActorContext.current().userId) { "Staff reopen tests" }
        val now = clock.nowMicros()
        validated.forEach { test ->
            val validatedBy = checkNotNull(test.validatedBy) { "A validated test names who" }
            val validatedAt = checkNotNull(test.validatedAt) { "A validated test says when" }
            results.reopen(test.id, test.version, TestReopening(reason, by, now, validatedBy, validatedAt))
            // Its values go by the patient's sex and age as corrected since it was validated (ADR-103).
            reread.reopened(test)
            auditLog.record(
                AuditEntry(
                    "results.test-result.reopened",
                    TestResultIntake.ENTITY,
                    test.id.value,
                    Purpose.CARE,
                    // The reason stays with the reopening: the trail holds IDs.
                    mapOf("validatedBy" to validatedBy.value),
                ),
            )
        }
        reflexes.withdraw(validated.map { it.id })
        orderItems.reopened(validated.map { it.orderItemId })
    }
}

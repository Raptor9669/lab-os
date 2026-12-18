package com.labos.results.internal.app

import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.Purpose
import com.labos.results.ResultReopening
import com.labos.results.TestResultId
import com.labos.results.internal.db.TestResultRepository
import com.labos.results.internal.domain.TestResultStatus
import org.springframework.stereotype.Component

/**
 * Reopens validated tests for a report's amendment (ADR-073): each goes back to waiting for
 * validation with its values, so the bench replaces those that were wrong, with a reason, and
 * validates it again. The audit trail keeps who validated it before; the amendment, why.
 */
@Component
internal class ReopenResults(
    private val results: TestResultRepository,
    private val auditLog: AuditLog,
) : ResultReopening {
    override fun reopen(tests: Collection<TestResultId>) {
        results.lockAndFindAll(tests).values.filter { it.status == TestResultStatus.VALIDATED }.sortedBy { it.id.value }.forEach { test ->
            results.reopen(test.id, test.version)
            auditLog.record(
                AuditEntry(
                    "results.test-result.reopened",
                    TestResultIntake.ENTITY,
                    test.id.value,
                    Purpose.CARE,
                    mapOf("validatedBy" to checkNotNull(test.validatedBy) { "A validated test names who" }.value),
                ),
            )
        }
    }
}

package com.labos.results.internal.app

import com.labos.catalog.TestVersionDetails
import com.labos.results.internal.db.TestResultRepository
import com.labos.results.internal.domain.DeltaCheck
import com.labos.results.internal.domain.Evaluation
import com.labos.results.internal.domain.Flag
import com.labos.results.internal.domain.TestResult
import org.springframework.stereotype.Component
import java.time.Duration

/**
 * Compares a value with the patient's last of the same parameter (ADR-070), within the transaction
 * that records it. Part of the use cases recording values, which check permissions.
 */
@Component
internal class DeltaChecks(
    private val results: TestResultRepository,
) {
    /**
     * The delta check of [evaluation], a value of [definition] in [test]: null when the parameter has
     * no rule, the value isn't a plain number in its unit, the test result was made before checks,
     * or the patient has no last value within the rule's days.
     */
    fun check(
        test: TestResult,
        definition: TestVersionDetails.Parameter,
        evaluation: Evaluation,
    ): DeltaCheck? {
        val rule = definition.delta ?: return null
        val unit = definition.unit ?: return null
        val patient = test.patientId ?: return null
        val testId = test.testId ?: return null
        if (evaluation.flag == Flag.NOT_NUMERIC || evaluation.flag == Flag.UNIT_MISMATCH || evaluation.unit != unit) return null
        val value = evaluation.reported.toBigDecimalOrNull() ?: return null
        val from = test.collectedAt.minus(Duration.ofDays(rule.withinDays.toLong()))
        val previous = results.lastValidated(patient, testId, definition.code, unit, from, test.collectedAt, test.id) ?: return null
        return DeltaCheck.of(value, previous, rule)
    }
}

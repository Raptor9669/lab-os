package com.labos.results.internal.app

import com.labos.catalog.TestVersionDetails
import com.labos.identity.Patients
import com.labos.results.internal.db.HistoryRepository
import com.labos.results.internal.db.TestResultRepository
import com.labos.results.internal.domain.DeltaCheck
import com.labos.results.internal.domain.Evaluation
import com.labos.results.internal.domain.Flag
import com.labos.results.internal.domain.TestResult
import org.springframework.stereotype.Component
import java.time.Duration

/**
 * Compares a value with the patient's last of the same parameter (ADR-070), within the transaction
 * that records it: a validated Lab OS value or a migrated one from the lab's earlier system,
 * whichever was collected last (ADR-093). The patient is the person, so the last value may be on a
 * record merged with theirs (ADR-059). Part of the use cases recording values, which check permissions.
 */
@Component
internal class DeltaChecks(
    private val results: TestResultRepository,
    private val history: HistoryRepository,
    private val patients: Patients,
) {
    /**
     * The delta check of [evaluation], a value of [definition] in [test]: null when the parameter has
     * no rule, the value isn't a plain number in its unit, the test result was made before checks,
     * or the patient has no last value, Lab OS's or migrated, within the rule's days.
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
        val records = patients.records(patient)?.all ?: setOf(patient)
        val validated = results.lastValidated(records, testId, definition.code, unit, from, test.collectedAt, test.id)
        val migrated = history.lastNumber(records, testId, definition.code, unit, from, test.collectedAt)
        val previous = listOfNotNull(validated, migrated).maxByOrNull { it.collectedAt } ?: return null
        return DeltaCheck.of(value, previous, rule)
    }
}

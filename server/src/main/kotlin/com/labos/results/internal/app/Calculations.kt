package com.labos.results.internal.app

import com.labos.catalog.TestVersionDetails
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.Ids
import com.labos.platform.Purpose
import com.labos.platform.TenantContext
import com.labos.results.events.ResultRecorded
import com.labos.results.internal.db.TestResultRepository
import com.labos.results.internal.domain.ParameterResult
import com.labos.results.internal.domain.RecordedValue
import com.labos.results.internal.domain.ResultRules
import com.labos.results.internal.domain.Revision
import com.labos.results.internal.domain.TestResult
import com.labos.results.internal.domain.ValueSource
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Component
import java.math.BigDecimal
import java.time.Instant

/**
 * Works out calculated parameters again when a value they use is recorded (ADR-071), within the
 * transaction that records it. Part of the use cases recording values, which check permissions.
 */
@Component
internal class Calculations(
    private val results: TestResultRepository,
    private val deltaChecks: DeltaChecks,
    private val auditLog: AuditLog,
    private val events: ApplicationEventPublisher,
) {
    /**
     * Records a new value of each calculated parameter of [test] that [changed], now at [revision],
     * feeds, once all of its inputs have values: worked out by [version]'s formula, or saying it
     * can't be when they don't give a number. Returns the values recorded.
     */
    fun recalculate(
        test: TestResult,
        version: TestVersionDetails,
        changed: ParameterResult,
        revision: Revision,
    ): List<RecordedValue> {
        val current = test.parameters.associate { it.code to if (it.id == changed.id) revision else it.current }
        return version.parameters
            .filter { it.calculation?.formula?.inputs?.contains(changed.code) == true }
            .mapNotNull { definition ->
                val parameter = test.parameters.first { it.code == definition.code }
                val calculated = calculate(test, definition, parameter, current, revision) ?: return@mapNotNull null
                record(test, parameter, calculated)
                RecordedValue(parameter, calculated)
            }
    }

    /**
     * Works out again each calculated parameter of [test], now read against its patient as corrected, whose
     * formula uses their age or sex (ADR-149). Returns the values that changed, for [reason], not yet saved.
     */
    fun forPatient(
        test: TestResult,
        version: TestVersionDetails,
        reason: String,
        at: Instant,
    ): List<RecordedValue> {
        val current = test.parameters.associate { it.code to it.current }
        return version.parameters
            .filter { it.calculation?.formula?.usesPatient == true }
            .mapNotNull { definition ->
                val parameter = test.parameters.first { it.code == definition.code }
                val before = parameter.current ?: return@mapNotNull null
                calculate(test, definition, parameter, current, before.copy(recordedAt = at), reason)?.let { RecordedValue(parameter, it) }
            }
    }

    /** [parameter]'s next revision from [current] values, or null while an input has none or the value stays the same. */
    private fun calculate(
        test: TestResult,
        definition: TestVersionDetails.Parameter,
        parameter: ParameterResult,
        current: Map<String, Revision?>,
        cause: Revision,
        reason: String = INPUTS_CHANGED,
    ): Revision? {
        val formula = checkNotNull(definition.calculation).formula
        val inputs = formula.inputs.associateWith { current[it] }
        if (inputs.values.any { it == null }) return null
        val numbers = inputs.mapNotNull { (code, revision) -> revision?.let(::numberOf)?.let { code to it } }.toMap()
        val value = formula.evaluate(numbers, test.patient.forFormula(test.collectedAt))?.toPlainString() ?: NOT_CALCULABLE
        if (parameter.current?.value == value) return null
        val evaluation = ResultRules.evaluate(value, definition, test.patient)
        return Revision(
            number = parameter.revisions.size + 1,
            value = value,
            evaluation = evaluation,
            source = ValueSource.CALCULATED,
            analyzer = null,
            reason = parameter.reasonFor(reason),
            recordedAt = cause.recordedAt,
            recordedBy = cause.recordedBy,
            delta = deltaChecks.check(test, definition, evaluation),
            formula = formula.text,
        )
    }

    private fun record(
        test: TestResult,
        parameter: ParameterResult,
        revision: Revision,
    ) {
        results.addRevision(parameter.id, revision)
        auditLog.record(
            AuditEntry(
                "results.result.calculated",
                TestResultIntake.ENTITY,
                test.id.value,
                Purpose.CARE,
                detail = mapOf("result" to parameter.id, "revision" to revision.number),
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
    }

    /** An input's value as a number: its reported value, unless it isn't a plain number in the parameter's unit. */
    private fun numberOf(revision: Revision): BigDecimal? =
        revision.evaluation
            .takeUnless { it.flag?.unread == true }
            ?.reported
            ?.toBigDecimalOrNull()

    companion object {
        /** A calculated value whose inputs don't give a number, such as a division by 0: it needs review. */
        const val NOT_CALCULABLE = "Not calculable"

        /** Why a calculated value replaces the one before it. */
        const val INPUTS_CHANGED = "A value it is calculated from changed"
    }
}

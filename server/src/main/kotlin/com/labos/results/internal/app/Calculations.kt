package com.labos.results.internal.app

import com.labos.catalog.TestVersionDetails
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.Ids
import com.labos.platform.Purpose
import com.labos.platform.TenantContext
import com.labos.results.events.ResultRecorded
import com.labos.results.internal.db.TestResultRepository
import com.labos.results.internal.domain.Flag
import com.labos.results.internal.domain.ParameterResult
import com.labos.results.internal.domain.ResultRules
import com.labos.results.internal.domain.Revision
import com.labos.results.internal.domain.TestResult
import com.labos.results.internal.domain.ValueSource
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Component
import java.math.BigDecimal
import java.util.UUID

/**
 * Works out calculated parameters again when a value they use is recorded (ADR-071), within the
 * transaction that records it. Part of the use cases recording values, which check permissions.
 */
@Component
internal class Calculations(
    private val results: TestResultRepository,
    private val criticalAlerts: CriticalAlertTracker,
    private val deltaChecks: DeltaChecks,
    private val auditLog: AuditLog,
    private val events: ApplicationEventPublisher,
) {
    /**
     * Records a new value of each calculated parameter of [test] that [changed], now at [revision],
     * feeds, once all of its inputs have values: worked out by [version]'s formula, or saying it
     * can't be when they don't give a number. Returns the parameters given their first value.
     */
    fun recalculate(
        test: TestResult,
        version: TestVersionDetails,
        changed: ParameterResult,
        revision: Revision,
    ): Set<UUID> {
        val current = test.parameters.associate { it.code to if (it.id == changed.id) revision else it.current }
        return version.parameters
            .filter { it.calculation?.formula?.inputs?.contains(changed.code) == true }
            .mapNotNull { definition ->
                val parameter = test.parameters.first { it.code == definition.code }
                val calculated = calculate(test, definition, parameter, current, revision) ?: return@mapNotNull null
                record(test, parameter, calculated)
                parameter.id.takeIf { parameter.current == null }
            }.toSet()
    }

    /** [parameter]'s next revision from [current] values, or null while an input has none or the value stays the same. */
    private fun calculate(
        test: TestResult,
        definition: TestVersionDetails.Parameter,
        parameter: ParameterResult,
        current: Map<String, Revision?>,
        cause: Revision,
    ): Revision? {
        val formula = checkNotNull(definition.calculation).formula
        val inputs = formula.inputs.associateWith { current[it] }
        if (inputs.values.any { it == null }) return null
        val numbers = inputs.mapNotNull { (code, revision) -> revision?.let(::numberOf)?.let { code to it } }.toMap()
        val value = formula.evaluate(numbers)?.toPlainString() ?: NOT_CALCULABLE
        if (parameter.current?.value == value) return null
        val evaluation = ResultRules.evaluate(value, definition, test.patientSex, test.ageDays)
        return Revision(
            number = parameter.revisions.size + 1,
            value = value,
            evaluation = evaluation,
            source = ValueSource.CALCULATED,
            analyzer = null,
            reason = if (parameter.current == null) null else INPUTS_CHANGED,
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
        criticalAlerts.recorded(test, parameter, revision)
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
            .takeUnless { it.flag == Flag.NOT_NUMERIC || it.flag == Flag.UNIT_MISMATCH }
            ?.reported
            ?.toBigDecimalOrNull()

    companion object {
        /** A calculated value whose inputs don't give a number, such as a division by 0: it needs review. */
        const val NOT_CALCULABLE = "Not calculable"

        /** Why a calculated value replaces the one before it. */
        const val INPUTS_CHANGED = "A value it is calculated from changed"
    }
}

package com.labos.results.internal.web

import com.labos.catalog.TestVersionDetails
import com.labos.platform.atUtc
import com.labos.results.internal.app.TestResultRecord
import com.labos.results.internal.domain.DeltaCheck
import com.labos.results.internal.domain.LateValue
import com.labos.results.internal.domain.RangeUsed
import com.labos.results.internal.domain.ResultRules
import com.labos.results.internal.domain.Revision
import com.labos.results.internal.web.api.model.Answer
import com.labos.results.internal.web.api.model.Flag
import com.labos.results.internal.web.api.model.ParameterResult
import com.labos.results.internal.web.api.model.PatientSex
import com.labos.results.internal.web.api.model.Reopening
import com.labos.results.internal.web.api.model.TestResultDetails
import com.labos.results.internal.web.api.model.TestResultStatus
import com.labos.results.internal.web.api.model.TestResultSummary
import com.labos.results.internal.web.api.model.ValueSource
import org.springframework.core.convert.converter.Converter
import org.springframework.stereotype.Component
import java.math.BigDecimal
import java.math.RoundingMode
import com.labos.results.internal.web.api.model.DeltaCheck as DeltaCheckView
import com.labos.results.internal.web.api.model.LateValue as LateValueView
import com.labos.results.internal.web.api.model.RangeUsed as RangeUsedView
import com.labos.results.internal.web.api.model.Revision as RevisionView
import com.labos.results.internal.web.api.model.RevisionKind as RevisionKindView

internal fun TestResultRecord.toSummary(): TestResultSummary =
    TestResultSummary(
        id = test.id.value,
        version = test.version,
        status = TestResultStatus.forValue(test.status.code),
        sampleId = test.sampleId,
        visitId = visit.id.value,
        visitNumber = visit.number,
        patientName = visit.patientName,
        patientNumber = visit.patientNumber,
        patientSex = PatientSex.forValue(test.patientSex.code),
        patientAgeDays = test.ageDays,
        testCode = version.testCode,
        testName = version.name,
        collectedAt = test.collectedAt.atUtc(),
        acceptedAt = test.acceptedAt.atUtc(),
        parameters = test.parameters.size,
        propertyValues = test.parameters.count { it.current != null },
        flagged = test.parameters.count { it.current != null && it.needsReview },
        reviewNeeded = test.needsReview,
        sensitive = version.sensitive,
        qcHeld = qcHeld,
        urgent = test.urgent.takeIf { it },
    )

internal fun TestResultRecord.toDetails(): TestResultDetails {
    val summary = toSummary()
    val definitions = version.parameters.associateBy { it.code }
    return TestResultDetails(
        id = summary.id,
        version = summary.version,
        status = summary.status,
        sampleId = summary.sampleId,
        visitId = summary.visitId,
        visitNumber = summary.visitNumber,
        patientName = summary.patientName,
        patientNumber = summary.patientNumber,
        patientSex = summary.patientSex,
        patientAgeDays = summary.patientAgeDays,
        testCode = summary.testCode,
        testName = summary.testName,
        collectedAt = summary.collectedAt,
        acceptedAt = summary.acceptedAt,
        parameters = summary.parameters,
        propertyValues = summary.propertyValues,
        flagged = summary.flagged,
        reviewNeeded = summary.reviewNeeded,
        sensitive = summary.sensitive,
        qcHeld = summary.qcHeld,
        urgent = summary.urgent,
        method = version.method,
        validatedAt = test.validatedAt?.atUtc(),
        validatedBy = test.validatedBy?.value,
        // The bench is shown why the test is back while it waits; once validated again, its history is the audit trail's.
        reopened =
            test.reopenings.lastOrNull()?.takeIf { test.validatedAt == null }?.let {
                Reopening(reason = it.reason, reopenedAt = it.reopenedAt.atUtc(), reopenedBy = it.reopenedBy.value)
            },
        patientCorrected = test.patientCorrected.takeIf { it },
        results =
            test.parameters.map { parameter ->
                val definition = definitions[parameter.code]
                ParameterResult(
                    code = parameter.code,
                    name = definition?.name ?: parameter.code,
                    unit = definition?.unit,
                    answers = definition?.answers?.takeIf { it.isNotEmpty() }?.map { Answer(it.label, it.abnormal) },
                    narrative = definition?.narrative?.takeIf { it },
                    formula = definition?.calculation?.formula?.text,
                    range =
                        definition
                            ?.takeIf { it.unit != null && it.answers.isEmpty() }
                            ?.let { ResultRules.rangeUsed(it, test.patientSex, test.ageDays) }
                            ?.toView(definition.decimals),
                    value = parameter.current?.toView(definition),
                    revisions = parameter.revisions.map { it.toView(definition) },
                    afterHandEntry = parameter.afterHandEntry.takeIf { it },
                    analyzerRepeated = parameter.analyzerRepeated.takeIf { it },
                    lateValues = parameter.lateValues.takeIf { it.isNotEmpty() }?.map { it.toView() },
                )
            },
    )
}

private fun LateValue.toView(): LateValueView =
    LateValueView(
        value = value,
        analyzerId = analyzerId.value,
        analyzerUnits = units,
        analyzerFlags = flags,
        receivedAt = receivedAt.atUtc(),
    )

private fun Revision.toView(definition: TestVersionDetails.Parameter?): RevisionView =
    RevisionView(
        number = number,
        value = value,
        reportedValue = evaluation.reported,
        source = ValueSource.forValue(source.code),
        recordedAt = recordedAt.atUtc(),
        flag = evaluation.flag?.let { Flag.forValue(it.code) },
        range = evaluation.range?.toView(definition?.decimals),
        analyzerId = analyzer?.analyzerId?.value,
        analyzerUnits = analyzer?.units,
        analyzerFlags = analyzer?.flags,
        analyzerStatus = analyzer?.status?.takeIf { it.isNotBlank() },
        analyzerUnsettled = analyzer?.unsettled?.takeIf { it },
        reason = reason,
        recordedBy = recordedBy?.value,
        kind = RevisionKindView.forValue(kind.code),
        dilutionFactor = dilutionFactor,
        delta = delta?.toView(definition?.decimals),
        formula = formula,
    )

/** The delta check, its values to the parameter's decimals (ADR-070). */
private fun DeltaCheck.toView(decimals: Int?): DeltaCheckView =
    DeltaCheckView(
        previousValue = previousValue.shown(decimals),
        previousMigrated = previousMigrated,
        previousCollectedAt = previousCollectedAt.atUtc(),
        withinDays = withinDays,
        failed = failed,
        maxChange = maxChange?.shown(decimals),
        maxPercent = maxPercent,
    )

/** The limits to the parameter's decimals, as they are printed. */
internal fun RangeUsed.toView(decimals: Int?): RangeUsedView =
    RangeUsedView(
        low = low?.shown(decimals),
        high = high?.shown(decimals),
        criticalLow = criticalLow?.shown(decimals),
        criticalHigh = criticalHigh?.shown(decimals),
    )

private fun BigDecimal.shown(decimals: Int?): String =
    (
        if (decimals ==
            null
        ) {
            this
        } else {
            setScale(decimals, RoundingMode.HALF_UP)
        }
    ).toPlainString()

/** Reads `?status=to-validate` as the contract spells it, not as the enum's name. */
@Component
internal class TestResultStatusConverter : Converter<String, TestResultStatus> {
    override fun convert(source: String): TestResultStatus = TestResultStatus.forValue(source)
}

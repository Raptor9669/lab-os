package com.labos.results.internal.web

import com.labos.catalog.TestVersionDetails
import com.labos.platform.atUtc
import com.labos.quality.QcStanding
import com.labos.results.internal.app.TestResultRecord
import com.labos.results.internal.domain.DeltaCheck
import com.labos.results.internal.domain.Evaluation
import com.labos.results.internal.domain.LateValue
import com.labos.results.internal.domain.ParameterResult
import com.labos.results.internal.domain.PatientBasis
import com.labos.results.internal.domain.PregnancyStage
import com.labos.results.internal.domain.RangeUsed
import com.labos.results.internal.domain.ResultRules
import com.labos.results.internal.domain.Revision
import com.labos.results.internal.domain.TestReopening
import com.labos.results.internal.web.api.model.Answer
import com.labos.results.internal.web.api.model.Department
import com.labos.results.internal.web.api.model.Flag
import com.labos.results.internal.web.api.model.PatientPregnancy
import com.labos.results.internal.web.api.model.PatientSex
import com.labos.results.internal.web.api.model.PossibleValues
import com.labos.results.internal.web.api.model.PrintedValue
import com.labos.results.internal.web.api.model.Reopening
import com.labos.results.internal.web.api.model.SampleRemark
import com.labos.results.internal.web.api.model.TestResultDetails
import com.labos.results.internal.web.api.model.TestResultStatus
import com.labos.results.internal.web.api.model.TestResultSummary
import com.labos.results.internal.web.api.model.ValueSource
import com.labos.results.internal.web.api.model.ValueWithdrawal
import org.springframework.core.convert.converter.Converter
import org.springframework.stereotype.Component
import java.math.BigDecimal
import java.math.RoundingMode
import com.labos.results.internal.web.api.model.DeltaCheck as DeltaCheckView
import com.labos.results.internal.web.api.model.LateValue as LateValueView
import com.labos.results.internal.web.api.model.NotMeasurable as NotMeasurableView
import com.labos.results.internal.web.api.model.ParameterResult as ParameterResultView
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
        patientSex = PatientSex.forValue(test.patient.sex.code),
        patientAgeDays = test.patient.ageDays,
        testCode = version.testCode,
        testName = version.name,
        collectedAt = test.collectedAt.atUtc(),
        acceptedAt = test.acceptedAt.atUtc(),
        parameters = test.parameters.size,
        propertyValues = test.parameters.count { it.current != null },
        flagged = test.parameters.count { it.current != null && it.needsReview },
        reviewNeeded = test.needsReview,
        sensitive = version.sensitive,
        qcHeld = qc.holds,
        qcMissing = (qc == QcStanding.MISSING || qc == QcStanding.MISSING_HELD).takeIf { it },
        urgent = test.urgent.takeIf { it },
        sampleRemarks = test.sampleRemarks.map { SampleRemark.forValue(it.code) }.takeIf { it.isNotEmpty() },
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
        qcMissing = summary.qcMissing,
        urgent = summary.urgent,
        sampleRemarks = summary.sampleRemarks,
        method = version.method,
        validatedAt = test.validatedAt?.atUtc(),
        validatedBy = test.validatedBy?.value,
        // The bench is shown why the test is back while it waits; once validated again, its history is the audit trail's.
        reopened =
            test.reopenings
                .lastOrNull()
                ?.takeIf { test.validatedAt == null }
                ?.toView(),
        patientCorrected = test.patientCorrected.takeIf { it },
        rangesCorrected = test.rangesCorrected.takeIf { it },
        patientPregnancy = test.patient.pregnancy.toView(),
        patientAgeFromDays = test.patient.ageFromDays.takeIf { test.patient.ageUncertain },
        patientAgeToDays = test.patient.ageToDays.takeIf { test.patient.ageUncertain },
        results = test.parameters.map { it.toResult(definitions[it.code], test.patient) },
    )
}

/** The parameter's values, with what its version's [definition] says of it and the range [patient] is held to. */
private fun ParameterResult.toResult(
    definition: TestVersionDetails.Parameter?,
    patient: PatientBasis,
): ParameterResultView =
    ParameterResultView(
        code = code,
        name = definition?.name ?: code,
        unit = definition?.unit,
        answers = definition?.answers?.takeIf { it.isNotEmpty() }?.map { Answer(it.label, it.abnormal) },
        narrative = definition?.narrative?.takeIf { it },
        formula = definition?.calculation?.formula?.text,
        range =
            definition
                ?.takeIf { it.unit != null && it.answers.isEmpty() }
                ?.let { ResultRules.rangeUsed(it, patient) }
                ?.toView(definition.decimals),
        possible = definition?.possible?.let { PossibleValues(it.low?.shown(definition.decimals), it.high?.shown(definition.decimals)) },
        value = current?.toView(definition),
        printed = current?.evaluation?.printed(definition),
        revisions = revisions.map { it.toView(definition) },
        afterHandEntry = afterHandEntry.takeIf { it },
        analyzerRepeated = analyzerRepeated.takeIf { it },
        lateValues = lateValues.takeIf { it.isNotEmpty() }?.map { it.toView() },
    )

private fun TestReopening.toView(): Reopening =
    Reopening(reason = reason, reopenedAt = reopenedAt.atUtc(), reopenedBy = reopenedBy.value)

private fun PregnancyStage.toView(): PatientPregnancy? = takeIf { it != PregnancyStage.NONE }?.let { PatientPregnancy.forValue(it.code) }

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
        analyzerUnitMissing = unitMissing.takeIf { it },
        reason = reason,
        recordedBy = recordedBy?.value,
        kind = RevisionKindView.forValue(kind.code),
        dilutionFactor = dilutionFactor,
        delta = delta?.toView(definition?.decimals),
        formula = formula,
        notMeasurable = notMeasurable?.let { NotMeasurableView.forValue(it.code) },
        withdrawn = withdrawal?.let { ValueWithdrawal(reason = it.reason, at = it.at.atUtc(), by = it.by.value) },
    )

/** The value as reports print it, when [definition] has a display unit for it (ADR-114). */
internal fun Evaluation.printed(definition: TestVersionDetails.Parameter?): PrintedValue? =
    definition
        ?.displayUnit
        ?.takeIf { it.covers(unit, listOf(reported)) }
        ?.let { PrintedValue(value = it.shown(reported), unit = it.label) }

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

/** Reads `?department=clinical_pathology` as the contract spells it. */
@Component
internal class WorklistDepartmentConverter : Converter<String, Department> {
    override fun convert(source: String): Department = Department.forValue(source)
}

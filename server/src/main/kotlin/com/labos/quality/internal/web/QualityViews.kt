package com.labos.quality.internal.web

import com.labos.catalog.TestId
import com.labos.instruments.AnalyzerId
import com.labos.platform.atUtc
import com.labos.quality.internal.app.LeveyJennings
import com.labos.quality.internal.app.QcNames
import com.labos.quality.internal.app.ResultsAtRisk
import com.labos.quality.internal.app.RunRecord
import com.labos.quality.internal.app.ViolationRecord
import com.labos.quality.internal.domain.QcControlId
import com.labos.quality.internal.domain.QcMaterial
import com.labos.quality.internal.domain.QcReading
import com.labos.quality.internal.domain.QcRule
import com.labos.quality.internal.domain.QcRuleSet
import com.labos.quality.internal.domain.QcTarget
import com.labos.quality.internal.domain.QcValue
import com.labos.quality.internal.web.api.model.LeveyJenningsPoint
import com.labos.quality.internal.web.api.model.QcAnalyzer
import com.labos.quality.internal.web.api.model.QcAnalyzerReading
import com.labos.quality.internal.web.api.model.QcReadingStatus
import com.labos.quality.internal.web.api.model.QcResultAtRisk
import com.labos.quality.internal.web.api.model.QcResultsAtRisk
import com.labos.quality.internal.web.api.model.QcRuleCode
import com.labos.quality.internal.web.api.model.QcRunStatus
import com.labos.quality.internal.web.api.model.QcTest
import com.labos.quality.internal.web.api.model.QcWaitingFor
import com.labos.quality.internal.web.api.model.LeveyJennings as LeveyJenningsView
import com.labos.quality.internal.web.api.model.QcControlId as QcControlIdView
import com.labos.quality.internal.web.api.model.QcMaterial as QcMaterialView
import com.labos.quality.internal.web.api.model.QcReading as QcReadingView
import com.labos.quality.internal.web.api.model.QcRuleSet as QcRuleSetView
import com.labos.quality.internal.web.api.model.QcRun as QcRunView
import com.labos.quality.internal.web.api.model.QcTarget as QcTargetView
import com.labos.quality.internal.web.api.model.QcViolation as QcViolationView

internal fun QcMaterial.toView(): QcMaterialView =
    QcMaterialView(
        id = id,
        name = name,
        lot = lot,
        level = level,
        expiresOn = expiresOn,
        retired = retiredAt != null,
        version = version,
    )

internal fun QcTarget.toView(names: QcNames): QcTargetView =
    QcTargetView(
        id = id,
        analyzer = names.analyzer(analyzerId),
        test = names.test(testId),
        parameterCode = parameterCode,
        parameterName = names.parameters[testId]?.get(parameterCode),
        material = names.materials.getValue(materialId).toView(),
        mean = mean,
        sd = sd,
        unit = unit,
        source = source,
        setAt = setAt.atUtc(),
    )

internal fun QcRuleSet.toView(): QcRuleSetView =
    QcRuleSetView(
        testId = testId.value,
        rules = codesOf(rules),
        chosen = chosen,
        updatedAt = updatedAt?.atUtc(),
    )

internal fun RunRecord.toView(names: QcNames): QcRunView =
    QcRunView(
        id = run.id,
        analyzer = names.analyzer(run.analyzerId),
        test = names.test(run.testId),
        runAt = run.runAt.atUtc(),
        status = QcRunStatus.forValue(run.status.code),
        recordedAt = run.recordedAt.atUtc(),
        readings = run.values.map { it.toView(run.testId, names) },
        violationId = violation?.id,
        fromAnalyzer = run.fromAnalyzer,
    )

internal fun QcControlId.toView(names: QcNames): QcControlIdView =
    QcControlIdView(names.analyzer(analyzerId), sampleId, names.materials.getValue(materialId).toView())

internal fun QcReading.toView(names: QcNames): QcAnalyzerReading =
    QcAnalyzerReading(
        id = id,
        analyzer = names.analyzer(analyzerId),
        receivedAt = receivedAt.atUtc(),
        sampleId = sampleId,
        code = code,
        value = value,
        units = units,
        status = QcReadingStatus.forValue(status.code),
        waitingFor = waitingFor?.let { QcWaitingFor.forValue(it.code) },
    )

internal fun ViolationRecord.toView(names: QcNames): QcViolationView =
    QcViolationView(
        id = violation.id,
        analyzer = names.analyzer(violation.analyzerId),
        test = names.test(violation.testId),
        rules = codesOf(violation.rules),
        raisedAt = violation.raisedAt.atUtc(),
        run = RunRecord(run, violation).toView(names),
        resolvedAt = violation.resolution?.at?.atUtc(),
        correctiveAction = violation.action?.text,
        actionRecordedAt = violation.action?.recordedAt?.atUtc(),
        countsAfresh = violation.action?.countsAfresh,
        resultsReview = violation.resolution?.resultsReview,
        resolvingRunId = violation.resolution?.runId,
        version = violation.version,
    )

internal fun ResultsAtRisk.toView(): QcResultsAtRisk =
    QcResultsAtRisk(
        from = from.atUtc(),
        items = results.map { QcResultAtRisk(it.id, it.sampleId, it.parameterCodes, it.measuredAt.atUtc(), it.validatedAt?.atUtc()) },
        more = more,
        lastGoodRunAt = lastGoodRunAt?.atUtc(),
        until = until?.atUtc(),
    )

internal fun LeveyJennings.toView(names: QcNames): LeveyJenningsView =
    LeveyJenningsView(
        analyzer = names.analyzer(subject.analyzerId),
        test = names.test(subject.testId),
        parameterCode = parameterCode,
        parameterName = names.parameters[subject.testId]?.get(parameterCode),
        material = material.toView(),
        unit = points.lastOrNull()?.value?.target?.unit,
        from = from,
        to = to,
        points =
            points.map { point ->
                LeveyJenningsPoint(
                    runId = point.runId,
                    runAt = point.runAt.atUtc(),
                    value = point.value.value,
                    mean = point.value.target.mean,
                    sd = point.value.target.sd,
                    z = point.value.z,
                    rules = codesOf(point.value.rules),
                )
            },
    )

private fun QcValue.toView(
    test: TestId,
    names: QcNames,
): QcReadingView =
    QcReadingView(
        material = names.materials.getValue(materialId).toView(),
        parameterCode = parameterCode,
        parameterName = names.parameters[test]?.get(parameterCode),
        value = value,
        mean = target.mean,
        sd = target.sd,
        unit = target.unit,
        z = z,
        rules = codesOf(rules),
    )

private fun QcNames.analyzer(id: AnalyzerId): QcAnalyzer = QcAnalyzer(id.value, analyzers.getValue(id).name)

private fun QcNames.test(id: TestId): QcTest = tests[id].let { QcTest(id.value, it?.code, it?.name) }

/** [rules] as the contract writes them, in the order of the table in ADR-083. */
private fun codesOf(rules: Set<QcRule>): List<QcRuleCode> = QcRule.entries.filter { it in rules }.map { QcRuleCode.forValue(it.code) }

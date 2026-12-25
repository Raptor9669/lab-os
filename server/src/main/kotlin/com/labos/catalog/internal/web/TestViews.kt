package com.labos.catalog.internal.web

import com.labos.catalog.SampleStability
import com.labos.catalog.SampleTemperature
import com.labos.catalog.internal.app.TestDetails
import com.labos.catalog.internal.app.TestReferences
import com.labos.catalog.internal.domain.AnswerForm
import com.labos.catalog.internal.domain.CalculationForm
import com.labos.catalog.internal.domain.DeltaForm
import com.labos.catalog.internal.domain.ParameterForm
import com.labos.catalog.internal.domain.PossibleValuesForm
import com.labos.catalog.internal.domain.RangeForm
import com.labos.catalog.internal.domain.RangeGap
import com.labos.catalog.internal.domain.RangeGaps
import com.labos.catalog.internal.domain.ReferenceRange
import com.labos.catalog.internal.domain.ReflexForm
import com.labos.catalog.internal.domain.ReflexRule
import com.labos.catalog.internal.domain.ReportCommentForm
import com.labos.catalog.internal.domain.StabilityForm
import com.labos.catalog.internal.domain.TestContentForm
import com.labos.catalog.internal.domain.TestListing
import com.labos.catalog.internal.domain.TestParameter
import com.labos.catalog.internal.domain.TestVersion
import com.labos.catalog.internal.domain.TestVersionStatus
import com.labos.catalog.internal.domain.TestVersionSummary
import com.labos.catalog.internal.domain.TimingForm
import com.labos.catalog.internal.web.api.model.Parameter
import com.labos.catalog.internal.web.api.model.RangeSex
import com.labos.catalog.internal.web.api.model.Test
import com.labos.catalog.internal.web.api.model.TestSummary
import com.labos.catalog.internal.web.api.model.TestVersionForm
import com.labos.catalog.internal.web.api.model.Tube
import com.labos.catalog.internal.web.api.model.TurnaroundTime
import com.labos.platform.atUtc
import com.labos.catalog.internal.web.api.model.Answer as AnswerView
import com.labos.catalog.internal.web.api.model.Calculation as CalculationView
import com.labos.catalog.internal.web.api.model.CollectionTiming as CollectionTimingView
import com.labos.catalog.internal.web.api.model.DeltaRule as DeltaRuleView
import com.labos.catalog.internal.web.api.model.Department as DepartmentView
import com.labos.catalog.internal.web.api.model.ParameterForm as ParameterFormView
import com.labos.catalog.internal.web.api.model.PossibleValues as PossibleValuesView
import com.labos.catalog.internal.web.api.model.RangeGap as RangeGapView
import com.labos.catalog.internal.web.api.model.ReferenceRange as ReferenceRangeView
import com.labos.catalog.internal.web.api.model.ReflexRule as ReflexRuleView
import com.labos.catalog.internal.web.api.model.ReportComment as ReportCommentView
import com.labos.catalog.internal.web.api.model.SampleStability as SampleStabilityView
import com.labos.catalog.internal.web.api.model.TestVersion as TestVersionView
import com.labos.catalog.internal.web.api.model.TestVersionStatus as TestVersionStatusView
import com.labos.catalog.internal.web.api.model.TestVersionSummary as TestVersionSummaryView
import com.labos.catalog.internal.web.api.model.Trimester as TrimesterView

internal fun TestVersionForm.toForm(): TestContentForm =
    TestContentForm(
        name = name,
        department = department.value,
        method = method,
        tube = tube.value,
        routineHours = turnaroundHours.routine,
        urgentHours = turnaroundHours.urgent,
        preparation = preparation,
        parameters = parameters.map { it.toForm() },
        sensitive = sensitive ?: false,
        stability = stability?.let { StabilityForm(it.roomHours, it.fridgeHours, it.frozenHours, it.source) },
        timing = timing?.let { TimingForm(it.moment.value, it.minutesAfter) },
        reportComment = reportComment?.let { ReportCommentForm(it.text, it.source) },
    )

private fun ParameterFormView.toForm(): ParameterForm =
    ParameterForm(
        code,
        name,
        baseTest,
        decimals,
        ranges.map { it.toForm() },
        answers.orEmpty().map { AnswerForm(it.label, it.abnormal) },
        narrative ?: false,
        delta?.let { DeltaForm(it.maxChange, it.maxPercent, it.withinDays, it.source) },
        calculation?.let { CalculationForm(it.formula, it.source) },
        reflexes.orEmpty().map { ReflexForm(it.testId, it.whenAbnormal, it.below, it.above, it.source) },
        displayUnit,
        possible?.let { PossibleValuesForm(it.low, it.high, it.source) },
    )

private fun ReferenceRangeView.toForm(): RangeForm =
    RangeForm(
        sex.value,
        ageFromDays,
        ageToDays,
        low,
        high,
        source,
        criticalLow,
        criticalHigh,
        trimester?.value,
    )

internal fun TestDetails.toView(): Test =
    Test(
        id = record.test.id,
        code = record.test.code,
        version = record.test.version,
        versions = record.versions.map { it.toView() },
        active = record.active?.toView(references),
        draft = record.draft?.toView(references),
        retiredAt = record.test.retiredAt?.atUtc(),
    )

internal fun TestVersion.toView(references: TestReferences): TestVersionView {
    val approved = status == TestVersionStatus.APPROVED
    val rejected = status == TestVersionStatus.REJECTED
    val reviewer = reviewedBy?.let { references.names[it] }
    return TestVersionView(
        number = number,
        status = status.toView(),
        name = content.name,
        department = content.department?.let { DepartmentView.forValue(it.code) },
        tube = Tube.forValue(content.tube.code),
        turnaroundHours = TurnaroundTime(content.routineHours, content.urgentHours),
        parameters = content.parameters.map { it.toView(references) },
        updatedAt = updatedAt.atUtc(),
        method = content.method,
        preparation = content.preparation,
        sensitive = content.sensitive,
        stability = content.stability?.toView(),
        timing = content.timing?.let { CollectionTimingView(CollectionTimingView.Moment.forValue(it.moment.code), it.minutesAfter) },
        reportComment = content.reportComment?.let { ReportCommentView(it.text, it.source) },
        approvedAt = reviewedAt?.takeIf { approved }?.atUtc(),
        approvedBy = reviewer?.takeIf { approved },
        reviewNote = reviewNote,
        rangeGapsReason = rangeGapsReason,
        rejectedAt = reviewedAt?.takeIf { rejected }?.atUtc(),
        rejectedBy = reviewer?.takeIf { rejected },
    )
}

private fun SampleStability.toView(): SampleStabilityView =
    SampleStabilityView(
        source = source,
        roomHours = hours[SampleTemperature.ROOM],
        fridgeHours = hours[SampleTemperature.FRIDGE],
        frozenHours = hours[SampleTemperature.FROZEN],
    )

private fun TestParameter.toView(references: TestReferences): Parameter =
    Parameter(
        code = code,
        name = name,
        baseTest = checkNotNull(references.baseTests[baseTest]) { "A published base test is never removed" }.toView(),
        ranges = ranges.map { it.toView() },
        decimals = decimals,
        answers = answers.takeIf { it.isNotEmpty() }?.map { AnswerView(it.label, it.abnormal) },
        narrative = narrative.takeIf { it },
        delta = delta?.let { DeltaRuleView(it.withinDays, it.source, it.maxChange, it.maxPercent) },
        calculation = calculation?.let { CalculationView(it.formula.text, it.source) },
        reflexes = reflexes.takeIf { it.isNotEmpty() }?.map { it.toView(references) },
        displayUnit = displayUnit?.label,
        possible = possible?.let { PossibleValuesView(it.source, it.low, it.high) },
        rangeGaps = RangeGaps.of(this).takeIf { it.isNotEmpty() }?.map { it.toView() },
    )

private fun RangeGap.toView(): RangeGapView =
    RangeGapView(RangeSex.forValue(sex.code), ageFromDays, ageToDays, trimester?.let { TrimesterView.forValue(it.code) })

private fun ReflexRule.toView(references: TestReferences): ReflexRuleView {
    val test = checkNotNull(references.reflexTests[testId]) { "A test is never removed" }
    return ReflexRuleView(
        testId = testId,
        testCode = test.code,
        testName = test.name,
        whenAbnormal = abnormal,
        source = source,
        below = below,
        above = above,
    )
}

private fun ReferenceRange.toView(): ReferenceRangeView =
    ReferenceRangeView(
        RangeSex.forValue(sex.code),
        ageFromDays,
        source,
        ageToDays,
        low,
        high,
        criticalLow,
        criticalHigh,
        trimester?.let { TrimesterView.forValue(it.code) },
    )

private fun TestVersionSummary.toView(): TestVersionSummaryView = TestVersionSummaryView(number, status.toView(), approvedAt?.atUtc())

private fun TestVersionStatus.toView(): TestVersionStatusView = TestVersionStatusView.forValue(code)

internal fun TestListing.toView(): TestSummary =
    TestSummary(id, code, name, activeVersion, draftStatus?.toView(), retired.takeIf { it })

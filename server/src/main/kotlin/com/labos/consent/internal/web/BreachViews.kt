package com.labos.consent.internal.web

import com.labos.consent.internal.app.ShownBreach
import com.labos.consent.internal.app.ShownNotice
import com.labos.consent.internal.domain.AssessmentAsked
import com.labos.consent.internal.domain.BreachAssessment
import com.labos.consent.internal.domain.BreachConsequence
import com.labos.consent.internal.domain.BreachData
import com.labos.consent.internal.domain.BreachEvent
import com.labos.consent.internal.domain.BreachKind
import com.labos.consent.internal.domain.BreachMeasure
import com.labos.consent.internal.domain.BreachReported
import com.labos.consent.internal.domain.BreachStep
import com.labos.consent.internal.domain.ObligationStanding
import com.labos.consent.internal.domain.PatientSelection
import com.labos.consent.internal.domain.ProcessingRecord
import com.labos.consent.internal.domain.ProcessingReview
import com.labos.consent.internal.domain.ProcessingReviewSummary
import com.labos.consent.internal.web.api.model.BreachAssessing
import com.labos.consent.internal.web.api.model.BreachEventKind
import com.labos.consent.internal.web.api.model.BreachNoticeKind
import com.labos.consent.internal.web.api.model.BreachNoticeSection
import com.labos.consent.internal.web.api.model.BreachObligationStatus
import com.labos.consent.internal.web.api.model.BreachObligationType
import com.labos.consent.internal.web.api.model.BreachPatients
import com.labos.consent.internal.web.api.model.BreachReport
import com.labos.consent.internal.web.api.model.ProcessingRecordFiduciary
import com.labos.consent.internal.web.api.model.ProcessingRecordNotice
import com.labos.consent.internal.web.api.model.ProcessingRecordProcessorsInner
import com.labos.consent.internal.web.api.model.ProcessingRecordPurposesInner
import com.labos.consent.internal.web.api.model.ProcessingRecordRetentionInner
import com.labos.consent.internal.web.api.model.ProcessingRecordRightsInner
import com.labos.consent.internal.web.api.model.RightsRequestType
import com.labos.platform.atUtc
import org.springframework.core.convert.converter.Converter
import org.springframework.stereotype.Component
import com.labos.consent.internal.web.api.model.BoardExtension as BoardExtensionView
import com.labos.consent.internal.web.api.model.Breach as BreachView
import com.labos.consent.internal.web.api.model.BreachAssessment as BreachAssessmentView
import com.labos.consent.internal.web.api.model.BreachClosure as BreachClosureView
import com.labos.consent.internal.web.api.model.BreachConsequence as BreachConsequenceView
import com.labos.consent.internal.web.api.model.BreachData as BreachDataView
import com.labos.consent.internal.web.api.model.BreachEvent as BreachEventView
import com.labos.consent.internal.web.api.model.BreachKind as BreachKindView
import com.labos.consent.internal.web.api.model.BreachMeasure as BreachMeasureView
import com.labos.consent.internal.web.api.model.BreachNotice as BreachNoticeView
import com.labos.consent.internal.web.api.model.BreachObligation as BreachObligationView
import com.labos.consent.internal.web.api.model.BreachStep as BreachStepView
import com.labos.consent.internal.web.api.model.PatientSelection as PatientSelectionView
import com.labos.consent.internal.web.api.model.ProcessingRecord as ProcessingRecordView
import com.labos.consent.internal.web.api.model.ProcessingReview as ProcessingReviewView
import com.labos.consent.internal.web.api.model.ProcessingReviewSummary as ProcessingReviewSummaryView

internal fun BreachReport.toReported(): BreachReported =
    BreachReported(
        summary = summary,
        description = description,
        location = location?.takeIf { it.isNotBlank() },
        occurredFrom = occurredFrom?.toInstant(),
        occurredUntil = occurredUntil?.toInstant(),
        awareAt = awareAt.toInstant(),
        drill = drill == true,
    )

internal fun BreachAssessing.toAsked(): AssessmentAsked =
    AssessmentAsked(
        personalData = personalData,
        certIn = certIn,
        kind = BreachKind.fromCode(kind.value),
        data = data.orEmpty().map { BreachData.fromCode(it.value) }.toSet(),
        affectedEstimate = affectedEstimate,
        consequences = consequences.orEmpty().map { BreachConsequence.fromCode(it.value) }.toSet(),
        measures = measures.orEmpty().map { BreachMeasure.fromCode(it.value) }.toSet(),
        steps = steps.orEmpty().map { BreachStep.fromCode(it.value) }.toSet(),
        impact = impact.orBlankNull(),
        mitigation = mitigation.orBlankNull(),
        facts = facts.orBlankNull(),
        findings = findings.orBlankNull(),
        remedial = remedial.orBlankNull(),
    )

internal fun PatientSelectionView.toSelection(): PatientSelection =
    when (method) {
        PatientSelectionView.Method.REGISTERED -> PatientSelection.Registered(registeredFrom, registeredUntil)
        PatientSelectionView.Method.NUMBERS -> PatientSelection.Numbers(numbers.orEmpty().toList())
    }

internal fun ShownBreach.toView(): BreachView =
    BreachView(
        id = incident.id,
        summary = incident.summary,
        description = incident.description,
        awareAt = incident.awareAt.atUtc(),
        reportedAt = incident.reportedAt.atUtc(),
        drill = incident.drill,
        state = if (incident.closure == null) BreachView.State.OPEN else BreachView.State.CLOSED,
        obligations = obligations.map { it.toView() },
        patients =
            BreachPatients(
                total = patients.total,
                told = patients.told,
                toldOtherwise = patients.toldOtherwise,
                waiting = patients.waiting,
                unreachable = patients.unreachable,
                held = patients.held,
                firstAddedAt = incident.patientNoticeFixed?.atUtc(),
            ),
        timeline = timeline.map { it.toView() },
        location = incident.location,
        occurredFrom = incident.occurredFrom?.atUtc(),
        occurredUntil = incident.occurredUntil?.atUtc(),
        assessment = incident.assessment?.toView(),
        boardExtension = incident.boardExtension?.let { BoardExtensionView(it.until.atUtc(), it.reference) },
        closure = incident.closure?.let { BreachClosureView(it.lessons, it.closedAt.atUtc()) },
    )

internal fun ShownNotice.toView(kind: BreachNoticeKind): BreachNoticeView =
    BreachNoticeView(
        notice = kind,
        language = document.language,
        languages = languages,
        drill = document.drill,
        sent = sent,
        templateVersion = document.templateVersion,
        title = document.title,
        sections = document.sections.map { BreachNoticeSection(it.paragraphs, it.items, it.heading) },
        text = document.text(),
    )

internal fun ProcessingRecord.toView(): ProcessingRecordView =
    ProcessingRecordView(
        generatedAt = generatedAt.atUtc(),
        confirmed = confirmed,
        fiduciary = ProcessingRecordFiduciary(fiduciary.name, fiduciary.address, fiduciary.contactEmail, fiduciary.contactPhone),
        notice = ProcessingRecordNotice(notice.template, notice.version, notice.publishedAt.atUtc()),
        purposes = purposes.map { ProcessingRecordPurposesInner(it.code, it.title, it.description, it.data, it.basis) },
        principals = principals,
        processors = processors.map { ProcessingRecordProcessorsInner(it.name, it.service, it.location) },
        safeguards = safeguards,
        storage = storage,
        retention = retention.map { ProcessingRecordRetentionInner(it.key, it.record, it.period, it.basis, it.confirmed) },
        rights = rights.map { ProcessingRecordRightsInner(RightsRequestType.forValue(it.type), it.days) },
    )

internal fun ProcessingReview.toView(): ProcessingReviewView = ProcessingReviewView(number, recordedAt.atUtc(), record.toView(), note)

internal fun ProcessingReviewSummary.toView(): ProcessingReviewSummaryView = ProcessingReviewSummaryView(number, recordedAt.atUtc(), note)

private fun BreachAssessment.toView(): BreachAssessmentView =
    BreachAssessmentView(
        personalData = asked.personalData,
        certIn = asked.certIn,
        kind = BreachKindView.forValue(asked.kind.code),
        data = asked.data.map { BreachDataView.forValue(it.code) }.toSet(),
        consequences = asked.consequences.map { BreachConsequenceView.forValue(it.code) }.toSet(),
        measures = asked.measures.map { BreachMeasureView.forValue(it.code) }.toSet(),
        steps = asked.steps.map { BreachStepView.forValue(it.code) }.toSet(),
        version = version,
        assessedAt = assessedAt.atUtc(),
        affectedEstimate = asked.affectedEstimate,
        impact = asked.impact,
        mitigation = asked.mitigation,
        facts = asked.facts,
        findings = asked.findings,
        remedial = asked.remedial,
    )

private fun ObligationStanding.toView(): BreachObligationView =
    BreachObligationView(
        type = BreachObligationType.forValue(obligation.code),
        status = BreachObligationStatus.forValue(status.code),
        dueAt = dueAt?.atUtc(),
        doneAt = doneAt?.atUtc(),
        reference = reference,
    )

private fun BreachEvent.toView(): BreachEventView =
    BreachEventView(
        at = at.atUtc(),
        kind = BreachEventKind.forValue(kind.code),
        text = note,
        version = version,
        reference = reference,
        count = count,
        until = until?.atUtc(),
    )

private fun String?.orBlankNull(): String? = this?.takeIf { it.isNotBlank() }

/** Reads `/notices/board_intimation` as the contract spells it, not as the enum's name. */
@Component
internal class BreachNoticeKindConverter : Converter<String, BreachNoticeKind> {
    override fun convert(source: String): BreachNoticeKind = BreachNoticeKind.forValue(source)
}

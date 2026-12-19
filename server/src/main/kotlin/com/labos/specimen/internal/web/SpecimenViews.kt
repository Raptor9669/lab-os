package com.labos.specimen.internal.web

import com.labos.platform.UserId
import com.labos.platform.atUtc
import com.labos.specimen.internal.app.LabelsPrinted
import com.labos.specimen.internal.app.RackContents
import com.labos.specimen.internal.app.RackSummary
import com.labos.specimen.internal.app.SpecimenDetails
import com.labos.specimen.internal.domain.Rejection
import com.labos.specimen.internal.domain.RejectionSummary
import com.labos.specimen.internal.domain.SampleRef
import com.labos.specimen.internal.domain.Step
import com.labos.specimen.internal.web.api.model.LabelPrint
import com.labos.specimen.internal.web.api.model.LabelPrinter
import com.labos.specimen.internal.web.api.model.RackReference
import com.labos.specimen.internal.web.api.model.Recollection
import com.labos.specimen.internal.web.api.model.RejectionCount
import com.labos.specimen.internal.web.api.model.SampleReference
import com.labos.specimen.internal.web.api.model.Sex
import com.labos.specimen.internal.web.api.model.SpecimenDisposal
import com.labos.specimen.internal.web.api.model.SpecimenPatient
import com.labos.specimen.internal.web.api.model.SpecimenRejection
import com.labos.specimen.internal.web.api.model.SpecimenStatus
import com.labos.specimen.internal.web.api.model.SpecimenStep
import com.labos.specimen.internal.web.api.model.SpecimenStorage
import com.labos.specimen.internal.web.api.model.SpecimenTest
import com.labos.specimen.internal.web.api.model.SpecimenVisit
import com.labos.specimen.internal.web.api.model.Tube
import com.labos.specimen.internal.web.api.model.EntryMode as EntryModeView
import com.labos.specimen.internal.web.api.model.Placement as PlacementView
import com.labos.specimen.internal.web.api.model.Rack as RackView
import com.labos.specimen.internal.web.api.model.RackContents as RackContentsView
import com.labos.specimen.internal.web.api.model.RackTemperature as RackTemperatureView
import com.labos.specimen.internal.web.api.model.RecollectionMessage as RecollectionMessageView
import com.labos.specimen.internal.web.api.model.RecollectionStatus as RecollectionStatusView
import com.labos.specimen.internal.web.api.model.RejectionReason as RejectionReasonView
import com.labos.specimen.internal.web.api.model.RejectionSummary as RejectionSummaryView
import com.labos.specimen.internal.web.api.model.Specimen as SpecimenView
import com.labos.specimen.internal.web.api.model.WasteCategory as WasteCategoryView

internal fun SpecimenDetails.toView(): SpecimenView =
    SpecimenView(
        id = specimen.id.value,
        sampleId = specimen.sampleId.value,
        tube = Tube.forValue(specimen.tube.code),
        status = SpecimenStatus.forValue(specimen.status.code),
        siteId = specimen.siteId.value,
        visit = SpecimenVisit(id = visit.id.value, number = visit.number),
        patient =
            SpecimenPatient(
                id = visit.patientId.value,
                number = visit.patientNumber,
                fullName = visit.patientName,
                sex = Sex.forValue(visit.patientSex.code),
                birthDate = visit.patientBirthDate,
                birthDateApproximate = visit.patientBirthDateApproximate,
            ),
        tests = tests.map { SpecimenTest(orderItemId = it.id.value, code = it.testCode, name = it.testName) },
        labelled = specimen.labelled.toView(staffNames),
        collected = specimen.collected?.toView(staffNames),
        received = specimen.received?.toView(staffNames),
        accepted = specimen.accepted?.toView(staffNames),
        rejection = specimen.rejection?.toView(staffNames),
        recollectionOf = specimen.recollectionOf?.toView(),
        aliquotOf = specimen.aliquotOf?.toView(),
        aliquots = specimen.aliquots.map { it.toView() },
        entryMode = EntryModeView.forValue(specimen.entryMode.code),
        recordedAt = specimen.recordedAt?.atUtc(),
        storage =
            specimen.storage?.let {
                SpecimenStorage(
                    rack = RackReference(it.rack.id.value, it.rack.name),
                    position = it.position.code,
                    at = it.stored.at.atUtc(),
                    by = it.stored.by?.let(staffNames::get),
                )
            },
        disposal =
            specimen.disposal?.let {
                SpecimenDisposal(
                    category = WasteCategoryView.forValue(it.category.code),
                    at = it.disposed.at.atUtc(),
                    by = it.disposed.by?.let(staffNames::get),
                )
            },
    )

internal fun RackSummary.toView(): RackView =
    RackView(
        id = rack.id.value,
        siteId = rack.siteId.value,
        siteName = siteName,
        name = rack.name,
        rows = rack.rows,
        columns = rack.columns,
        temperature = RackTemperatureView.forValue(rack.temperature.code),
        occupied = occupied,
        createdAt = rack.createdAt.atUtc(),
        retiredAt = rack.retiredAt?.atUtc(),
    )

internal fun RackContents.toView(): RackContentsView =
    RackContentsView(
        rack = summary.toView(),
        placements =
            placements.map {
                PlacementView(
                    position = it.position.code,
                    specimenId = it.specimenId.value,
                    sampleId = it.sampleId.value,
                    tube = Tube.forValue(it.tube.code),
                    storedAt = it.storedAt.atUtc(),
                )
            },
    )

private fun Rejection.toView(staffNames: Map<UserId, String>): SpecimenRejection =
    SpecimenRejection(
        reason = RejectionReasonView.forValue(reason.code),
        note = note,
        at = rejected.at.atUtc(),
        by = rejected.by?.let(staffNames::get),
        recollection =
            Recollection(
                status = RecollectionStatusView.forValue(task.code),
                sample = recollectedAs?.toView(),
                note = closingNote,
                at = settled?.at?.atUtc(),
                by = settled?.by?.let(staffNames::get),
                message =
                    message?.let {
                        RecollectionMessageView(
                            channel = RecollectionMessageView.Channel.forValue(it.channel),
                            at = it.sent.at.atUtc(),
                            by = it.sent.by?.let(staffNames::get),
                        )
                    },
            ),
    )

private fun SampleRef.toView(): SampleReference = SampleReference(specimenId = id.value, sampleId = sampleId.value)

internal fun RejectionSummary.toView(): RejectionSummaryView =
    RejectionSummaryView(
        from = period.from,
        until = period.until,
        received = received,
        rejected = rejected,
        reasons = reasons.map { (reason, count) -> RejectionCount(RejectionReasonView.forValue(reason.code), count) },
    )

private fun Step.toView(staffNames: Map<UserId, String>): SpecimenStep = SpecimenStep(at = at.atUtc(), by = by?.let(staffNames::get))

internal fun LabelsPrinted.toView(): LabelPrint =
    LabelPrint(
        printJobId = printJob.value,
        printer = LabelPrinter(printer.id.value, printer.name),
        sampleIds = sampleIds.map { it.value },
    )

package com.labos.specimen.internal.web

import com.labos.platform.UserId
import com.labos.platform.atUtc
import com.labos.specimen.internal.app.LabelsPrinted
import com.labos.specimen.internal.app.SpecimenDetails
import com.labos.specimen.internal.domain.Step
import com.labos.specimen.internal.web.api.model.LabelPrint
import com.labos.specimen.internal.web.api.model.LabelPrinter
import com.labos.specimen.internal.web.api.model.Sex
import com.labos.specimen.internal.web.api.model.SpecimenPatient
import com.labos.specimen.internal.web.api.model.SpecimenStatus
import com.labos.specimen.internal.web.api.model.SpecimenStep
import com.labos.specimen.internal.web.api.model.SpecimenTest
import com.labos.specimen.internal.web.api.model.SpecimenVisit
import com.labos.specimen.internal.web.api.model.Tube
import com.labos.specimen.internal.web.api.model.Specimen as SpecimenView

internal fun SpecimenDetails.toView(): SpecimenView =
    SpecimenView(
        id = specimen.id.value,
        sampleId = specimen.sampleId.value,
        tube = Tube.forValue(specimen.tube.code),
        status = SpecimenStatus.forValue(specimen.status.code),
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
    )

private fun Step.toView(staffNames: Map<UserId, String>): SpecimenStep = SpecimenStep(at = at.atUtc(), by = by?.let(staffNames::get))

internal fun LabelsPrinted.toView(): LabelPrint =
    LabelPrint(
        printJobId = printJob.value,
        printer = LabelPrinter(printer.id.value, printer.name),
        sampleIds = sampleIds.map { it.value },
    )

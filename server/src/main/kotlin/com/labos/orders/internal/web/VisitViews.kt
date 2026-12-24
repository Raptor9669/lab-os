package com.labos.orders.internal.web

import com.labos.catalog.CollectionTiming
import com.labos.catalog.PackageId
import com.labos.catalog.TestId
import com.labos.identity.PatientId
import com.labos.identity.PractitionerId
import com.labos.identity.ReferringPractitioner
import com.labos.orders.VisitRateCard
import com.labos.orders.internal.app.VisitDetails
import com.labos.orders.internal.domain.BackEntryForm
import com.labos.orders.internal.domain.OrderItem
import com.labos.orders.internal.domain.PregnancyCorrection
import com.labos.orders.internal.domain.PregnancyRecord
import com.labos.orders.internal.domain.Priority
import com.labos.orders.internal.domain.RateCardCorrection
import com.labos.orders.internal.domain.ReferrerCorrection
import com.labos.orders.internal.domain.VisitBackEntry
import com.labos.orders.internal.domain.VisitForm
import com.labos.orders.internal.domain.VisitMove
import com.labos.orders.internal.domain.VisitPackage
import com.labos.orders.internal.web.api.model.NewVisit
import com.labos.orders.internal.web.api.model.PregnancyAnswer
import com.labos.orders.internal.web.api.model.ReferringDoctor
import com.labos.platform.SiteId
import com.labos.platform.UserId
import com.labos.platform.atUtc
import com.labos.pricing.RateCardId
import com.labos.orders.internal.web.api.model.CollectionTiming as CollectionTimingView
import com.labos.orders.internal.web.api.model.OrderItem as OrderItemView
import com.labos.orders.internal.web.api.model.OrderItemStatus as OrderItemStatusView
import com.labos.orders.internal.web.api.model.PregnancyCorrection as PregnancyCorrectionView
import com.labos.orders.internal.web.api.model.Priority as PriorityView
import com.labos.orders.internal.web.api.model.RateCardCorrection as RateCardCorrectionView
import com.labos.orders.internal.web.api.model.ReferrerCorrection as ReferrerCorrectionView
import com.labos.orders.internal.web.api.model.Sex as SexView
import com.labos.orders.internal.web.api.model.Visit as VisitView
import com.labos.orders.internal.web.api.model.VisitBackEntry as VisitBackEntryView
import com.labos.orders.internal.web.api.model.VisitPackage as VisitPackageView
import com.labos.orders.internal.web.api.model.VisitPanel as VisitPanelView
import com.labos.orders.internal.web.api.model.VisitPatient as VisitPatientView
import com.labos.orders.internal.web.api.model.VisitPatientMove as VisitPatientMoveView
import com.labos.orders.internal.web.api.model.VisitRateCard as VisitRateCardView
import com.labos.orders.internal.web.api.model.VisitSite as VisitSiteView

internal fun NewVisit.toForm(): VisitForm =
    VisitForm(
        siteId = SiteId(siteId),
        patientId = PatientId(patientId),
        priority = Priority.fromCode(priority.value),
        tests = testIds.orEmpty().map(::TestId),
        packages = packageIds.orEmpty().map(::PackageId),
        pregnancy = PregnancyRecord(pregnant, gestationWeeks),
        rateCard = rateCardId?.let(::RateCardId),
        reference = rateCardReference,
        referringPractitioner = referringPractitionerId?.let(::PractitionerId),
        backEntry = backEntry?.let { BackEntryForm(it.occurredAt.toInstant(), it.paperReference) },
    )

internal fun VisitDetails.toView(): VisitView =
    VisitView(
        id = visit.id.value,
        number = visit.number,
        // A site is never deleted, so it is always found; its code also starts the visit number.
        site =
            VisitSiteView(
                id = visit.siteId.value,
                code = site?.code ?: visit.number.substringBefore('-'),
                name = site?.name ?: visit.number.substringBefore('-'),
            ),
        patient =
            VisitPatientView(
                id = visit.patientId.value,
                number = visit.patient.number,
                fullName = visit.patient.fullName,
                sex = SexView.forValue(visit.patient.sex.code),
                birthDate = visit.patient.birthDate,
                birthDateApproximate = visit.patient.birthDateApproximate,
                pregnant = visit.patient.pregnancy.pregnant,
                gestationWeeks = visit.patient.pregnancy.weeks,
            ),
        priority = PriorityView.forValue(visit.priority.code),
        items = visit.items.map { it.toView(preparations[it.testVersionId], timings[it.testVersionId]) },
        packages = visit.packages.map { it.toView() },
        panels = visit.panels.map { VisitPanelView(line = it.line, panelId = it.panelId.value, code = it.code, name = it.name) },
        totalPaise = visit.total.value,
        createdAt = visit.createdAt.atUtc(),
        createdBy = createdByName,
        rateCard = visit.rateCard?.toView(),
        referringDoctor = visit.referringDoctor?.toView(),
        referrerCorrections = corrections.map { (correction, by) -> correction.toView(by) },
        backEntry = visit.backEntry?.toView(backEntryNames),
        testingWithdrawnAt = visit.testingWithdrawnAt?.atUtc(),
        patientMoves = moves.map { (move, by) -> move.toView(by) },
        rateCardCorrections = rateCardCorrections.map { (correction, by) -> correction.toView(by) },
        pregnancyCorrections = pregnancyCorrections.map { (correction, by) -> correction.toView(by) },
    )

private fun ReferrerCorrection.toView(by: String?): ReferrerCorrectionView =
    ReferrerCorrectionView(
        id = id,
        previous = previous?.toView(),
        corrected = corrected?.toView(),
        reason = reason,
        correctedAt = correctedAt.atUtc(),
        correctedBy = by,
    )

private fun VisitMove.toView(by: String?): VisitPatientMoveView =
    VisitPatientMoveView(
        fromPatientId = from.value,
        fromPatientNumber = fromNumber,
        reason = reason,
        movedAt = movedAt.atUtc(),
        movedBy = by,
    )

private fun RateCardCorrection.toView(by: String?): RateCardCorrectionView =
    RateCardCorrectionView(
        id = id,
        previousCard = previous?.name,
        previousTotalPaise = previousTotal.value,
        card = corrected?.name,
        totalPaise = total.value,
        reason = reason,
        correctedAt = correctedAt.atUtc(),
        correctedBy = by,
    )

private fun PregnancyCorrection.toView(by: String?): PregnancyCorrectionView =
    PregnancyCorrectionView(
        id = id,
        previous = previous.toView(),
        corrected = corrected.toView(),
        reason = reason,
        correctedAt = correctedAt.atUtc(),
        correctedBy = by,
    )

private fun VisitPackage.toView(): VisitPackageView =
    VisitPackageView(line = line, packageId = packageId.value, code = code, name = name, amountPaise = amount.value)

private fun PregnancyRecord.toView(): PregnancyAnswer = PregnancyAnswer(pregnant = pregnant, gestationWeeks = weeks)

private fun VisitBackEntry.toView(names: Map<UserId, String>): VisitBackEntryView =
    VisitBackEntryView(
        occurredAt = occurredAt.atUtc(),
        paperReference = paperReference,
        recordedAt = recordedAt.atUtc(),
        recordedBy = names[recordedBy],
        reviewed = reviewed,
        reviewedAt = reviewedAt?.atUtc(),
        reviewedBy = reviewedBy?.let(names::get),
        reviewNote = reviewNote,
    )

private fun ReferringPractitioner.toView(): ReferringDoctor =
    ReferringDoctor(practitionerId = id.value, fullName = fullName, qualification = qualification)

private fun VisitRateCard.toView(): VisitRateCardView =
    VisitRateCardView(
        id = id.value,
        kind = VisitRateCardView.Kind.forValue(kind.code),
        name = name,
        referenceLabel = referenceLabel,
        reference = reference,
    )

private fun OrderItem.toView(
    preparation: String?,
    timing: CollectionTiming?,
): OrderItemView =
    OrderItemView(
        id = id.value,
        line = line,
        testId = testId.value,
        testCode = testCode,
        testName = testName,
        amountPaise = amount?.value,
        packageLine = packageLine,
        panelLine = panelLine,
        status = OrderItemStatusView.forValue(status.code),
        sentOutTo = sentOutTo,
        cancelReason = cancelReason,
        withdrawn = withdrawn,
        cancellable = cancellable,
        preparation = preparation,
        timing = timing?.let { CollectionTimingView(CollectionTimingView.Moment.forValue(it.moment.code), it.minutesAfter) },
    )

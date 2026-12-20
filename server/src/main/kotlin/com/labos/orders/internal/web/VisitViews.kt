package com.labos.orders.internal.web

import com.labos.catalog.PackageId
import com.labos.catalog.TestId
import com.labos.identity.PatientId
import com.labos.identity.PractitionerId
import com.labos.identity.ReferringPractitioner
import com.labos.orders.VisitRateCard
import com.labos.orders.internal.app.VisitDetails
import com.labos.orders.internal.domain.BackEntryForm
import com.labos.orders.internal.domain.OrderItem
import com.labos.orders.internal.domain.Priority
import com.labos.orders.internal.domain.VisitBackEntry
import com.labos.orders.internal.domain.VisitForm
import com.labos.orders.internal.web.api.model.NewVisit
import com.labos.orders.internal.web.api.model.ReferringDoctor
import com.labos.platform.SiteId
import com.labos.platform.UserId
import com.labos.platform.atUtc
import com.labos.pricing.RateCardId
import com.labos.orders.internal.web.api.model.OrderItem as OrderItemView
import com.labos.orders.internal.web.api.model.OrderItemStatus as OrderItemStatusView
import com.labos.orders.internal.web.api.model.Priority as PriorityView
import com.labos.orders.internal.web.api.model.ReferrerCorrection as ReferrerCorrectionView
import com.labos.orders.internal.web.api.model.Sex as SexView
import com.labos.orders.internal.web.api.model.Visit as VisitView
import com.labos.orders.internal.web.api.model.VisitBackEntry as VisitBackEntryView
import com.labos.orders.internal.web.api.model.VisitPackage as VisitPackageView
import com.labos.orders.internal.web.api.model.VisitPatient as VisitPatientView
import com.labos.orders.internal.web.api.model.VisitRateCard as VisitRateCardView
import com.labos.orders.internal.web.api.model.VisitSite as VisitSiteView

internal fun NewVisit.toForm(): VisitForm =
    VisitForm(
        siteId = SiteId(siteId),
        patientId = PatientId(patientId),
        priority = Priority.fromCode(priority.value),
        tests = testIds.orEmpty().map(::TestId),
        packages = packageIds.orEmpty().map(::PackageId),
        pregnant = pregnant,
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
                pregnant = visit.patient.pregnant,
            ),
        priority = PriorityView.forValue(visit.priority.code),
        items = visit.items.map { it.toView() },
        packages =
            visit.packages.map {
                VisitPackageView(
                    line = it.line,
                    packageId = it.packageId.value,
                    code = it.code,
                    name = it.name,
                    amountPaise = it.amount.value,
                )
            },
        totalPaise = visit.total.value,
        createdAt = visit.createdAt.atUtc(),
        createdBy = createdByName,
        rateCard = visit.rateCard?.toView(),
        referringDoctor = visit.referringDoctor?.toView(),
        referrerCorrections =
            corrections.map { (correction, by) ->
                ReferrerCorrectionView(
                    id = correction.id,
                    previous = correction.previous?.toView(),
                    corrected = correction.corrected?.toView(),
                    reason = correction.reason,
                    correctedAt = correction.correctedAt.atUtc(),
                    correctedBy = by,
                )
            },
        backEntry = visit.backEntry?.toView(backEntryNames),
    )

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

private fun OrderItem.toView(): OrderItemView =
    OrderItemView(
        id = id.value,
        line = line,
        testId = testId.value,
        testCode = testCode,
        testName = testName,
        amountPaise = amount?.value,
        packageLine = packageLine,
        status = OrderItemStatusView.forValue(status.code),
        sentOutTo = sentOutTo,
        cancelReason = cancelReason,
        cancellable = cancellable,
    )

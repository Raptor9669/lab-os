package com.labos.orders.internal.web

import com.labos.catalog.TestId
import com.labos.identity.PatientId
import com.labos.orders.VisitRateCard
import com.labos.orders.internal.app.VisitDetails
import com.labos.orders.internal.domain.OrderItem
import com.labos.orders.internal.domain.Priority
import com.labos.orders.internal.domain.VisitForm
import com.labos.orders.internal.web.api.model.NewVisit
import com.labos.platform.SiteId
import com.labos.platform.atUtc
import com.labos.pricing.RateCardId
import com.labos.orders.internal.web.api.model.OrderItem as OrderItemView
import com.labos.orders.internal.web.api.model.OrderItemStatus as OrderItemStatusView
import com.labos.orders.internal.web.api.model.Priority as PriorityView
import com.labos.orders.internal.web.api.model.Sex as SexView
import com.labos.orders.internal.web.api.model.Visit as VisitView
import com.labos.orders.internal.web.api.model.VisitPatient as VisitPatientView
import com.labos.orders.internal.web.api.model.VisitRateCard as VisitRateCardView
import com.labos.orders.internal.web.api.model.VisitSite as VisitSiteView

internal fun NewVisit.toForm(): VisitForm =
    VisitForm(
        siteId = SiteId(siteId),
        patientId = PatientId(patientId),
        priority = Priority.fromCode(priority.value),
        tests = testIds.map(::TestId),
        pregnant = pregnant,
        rateCard = rateCardId?.let(::RateCardId),
        reference = rateCardReference,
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
        totalPaise = visit.total.value,
        createdAt = visit.createdAt.atUtc(),
        createdBy = createdByName,
        rateCard = visit.rateCard?.toView(),
    )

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
        amountPaise = amount.value,
        status = OrderItemStatusView.forValue(status.code),
    )

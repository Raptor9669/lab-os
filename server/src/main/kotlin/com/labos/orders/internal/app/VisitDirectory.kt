package com.labos.orders.internal.app

import com.labos.orders.VisitId
import com.labos.orders.VisitSummary
import com.labos.orders.Visits
import com.labos.orders.internal.db.VisitRepository
import com.labos.orders.internal.domain.Priority
import com.labos.orders.internal.domain.Visit
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** Answers other modules with the current lab's visits. */
@Service
internal class VisitDirectory(
    private val visits: VisitRepository,
) : Visits {
    @Transactional(readOnly = true)
    override fun find(visit: VisitId): VisitSummary? = visits.find(visit)?.let(::summary)

    @Transactional(readOnly = true)
    override fun find(visits: Collection<VisitId>): Map<VisitId, VisitSummary> =
        this.visits.findAll(visits.toSet()).associate { it.id to summary(it) }

    @Transactional(readOnly = true)
    override fun findByNumber(number: String): VisitSummary? = visits.findByNumber(number)?.let(::summary)

    private fun summary(visit: Visit): VisitSummary =
        VisitSummary(
            id = visit.id,
            siteId = visit.siteId,
            number = visit.number,
            patientId = visit.patientId,
            patientNumber = visit.patient.number,
            patientName = visit.patient.fullName,
            patientSex = visit.patient.sex,
            patientBirthDate = visit.patient.birthDate,
            patientBirthDateApproximate = visit.patient.birthDateApproximate,
            // A cancelled test is no longer anyone's work (ADR-100).
            items =
                visit.liveItems.map {
                    VisitSummary.Item(it.id, it.line, it.testVersionId, it.testCode, it.testName, it.amount, it.packageLine, it.sentOutTo)
                },
            rateCard = visit.rateCard,
            referringDoctor = visit.referringDoctor,
            packages = visit.livePackages.map { VisitSummary.Package(it.line, it.packageId, it.code, it.name, it.amount) },
            backEnteredOccurredAt = visit.backEntry?.occurredAt,
            urgent = visit.priority == Priority.URGENT,
        )
}

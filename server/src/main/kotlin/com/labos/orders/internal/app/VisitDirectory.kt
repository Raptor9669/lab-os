package com.labos.orders.internal.app

import com.labos.identity.PatientId
import com.labos.orders.VisitId
import com.labos.orders.VisitSummary
import com.labos.orders.Visits
import com.labos.orders.internal.db.VisitRepository
import com.labos.orders.internal.domain.Priority
import com.labos.orders.internal.domain.Visit
import com.labos.platform.IST
import com.labos.platform.SiteId
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Instant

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

    @Transactional(readOnly = true)
    override fun linesMadeBetween(
        site: SiteId,
        from: Instant,
        until: Instant,
    ): Map<VisitId, Set<Int>> = visits.linesMadeBetween(site, from, until)

    @Transactional(readOnly = true)
    override fun idsOf(patients: Collection<PatientId>): List<VisitId> = visits.idsOf(patients)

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
            patientBorn = visit.patient.born,
            // A cancelled test is no longer anyone's work (ADR-100).
            items =
                visit.liveItems.map {
                    VisitSummary.Item(
                        id = it.id,
                        line = it.line,
                        testVersionId = it.testVersionId,
                        testCode = it.testCode,
                        testName = it.testName,
                        amount = it.amount,
                        packageLine = it.packageLine,
                        sentOutTo = it.sentOutTo,
                        panelLine = it.panelLine,
                    )
                },
            rateCard = visit.rateCard,
            referringDoctor = visit.referringDoctor,
            packages = visit.livePackages.map { VisitSummary.Package(it.line, it.packageId, it.code, it.name, it.amount) },
            panels = visit.panels.map { VisitSummary.Panel(it.line, it.name) },
            backEnteredOccurredAt = visit.backEntry?.occurredAt,
            urgent = visit.priority == Priority.URGENT,
            withdrawn = visit.items.filter { it.withdrawn }.map { VisitSummary.Withdrawn(it.testName, it.cancelReason.orEmpty()) },
            pregnancy =
                visit.patient.pregnancy.takeIf { it.pregnant == true }?.let {
                    // The desk's answer is of the day the patient came, which for a back-entered visit is the paper form's.
                    val came = visit.backEntry?.occurredAt ?: visit.createdAt
                    VisitSummary.Pregnancy(it.weeks, came.atZone(IST).toLocalDate())
                },
        )
}

package com.labos.orders.internal.app

import com.labos.orders.VisitId
import com.labos.orders.VisitSummary
import com.labos.orders.Visits
import com.labos.orders.internal.db.VisitRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** Answers other modules with the current lab's visits. */
@Service
internal class VisitDirectory(
    private val visits: VisitRepository,
) : Visits {
    @Transactional(readOnly = true)
    override fun find(visit: VisitId): VisitSummary? =
        visits.find(visit)?.let {
            VisitSummary(
                id = it.id,
                siteId = it.siteId,
                number = it.number,
                patientId = it.patientId,
                patientNumber = it.patient.number,
                patientName = it.patient.fullName,
                patientSex = it.patient.sex,
                patientBirthDate = it.patient.birthDate,
                patientBirthDateApproximate = it.patient.birthDateApproximate,
                items =
                    it.items.map { item ->
                        VisitSummary.Item(item.id, item.line, item.testVersionId, item.testCode, item.testName, item.amount)
                    },
            )
        }
}

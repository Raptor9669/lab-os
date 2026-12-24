package com.labos.specimen.internal.app

import com.labos.specimen.SpecimenId
import com.labos.specimen.SpecimenSummary
import com.labos.specimen.Specimens
import com.labos.specimen.internal.db.SpecimenRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
internal class SpecimenDirectory(
    private val specimens: SpecimenRepository,
) : Specimens {
    @Transactional(readOnly = true)
    override fun find(specimen: SpecimenId): SpecimenSummary? =
        specimens.find(specimen)?.let {
            SpecimenSummary(
                id = it.id,
                siteId = it.siteId,
                visitId = it.visitId,
                sampleId = it.sampleId.value,
                items = it.items,
                collectedAt = it.collected?.at,
                receivedAt = it.received?.at,
                acceptedAt = it.accepted?.at,
                rejectedAt = it.rejection?.rejected?.at,
                remarks = it.remarks,
            )
        }
}

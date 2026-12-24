package com.labos.reporting.internal.app

import com.labos.orders.VisitId
import com.labos.reporting.internal.db.ReportRepository
import com.labos.specimen.KeepReason
import com.labos.specimen.SampleNeeds
import com.labos.specimen.SpecimenId
import org.springframework.stereotype.Component

/** Has the lab keep a sample while its visit's report is to be signed or amended (REQ-SPEC-011, ADR-147). */
@Component
internal class UnsignedReportSamples(
    private val reports: ReportRepository,
) : SampleNeeds {
    override fun of(samples: Map<SpecimenId, VisitId>): Map<SpecimenId, KeepReason> {
        val unsigned = reports.unsigned(samples.values.toSet())
        return samples.filterValues { it in unsigned }.mapValues { KeepReason.REPORT_UNSIGNED }
    }
}

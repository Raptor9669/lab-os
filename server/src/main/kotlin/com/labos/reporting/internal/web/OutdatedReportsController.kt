package com.labos.reporting.internal.web

import com.labos.platform.ETags
import com.labos.platform.Purpose
import com.labos.platform.Requires
import com.labos.platform.atUtc
import com.labos.reporting.ReportVersionId
import com.labos.reporting.internal.ReportingPermissions
import com.labos.reporting.internal.app.DecideOutdatedReports
import com.labos.reporting.internal.app.OutdatedReportRow
import com.labos.reporting.internal.web.api.OutdatedReportsApi
import com.labos.reporting.internal.web.api.model.KeptAsSigned
import com.labos.reporting.internal.web.api.model.OutdatedReason
import com.labos.reporting.internal.web.api.model.OutdatedReportList
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.RestController
import java.util.UUID
import com.labos.reporting.internal.web.api.model.OutdatedReport as OutdatedReportView

/** Signed reports that no longer say what the lab's records say (contract: contracts/openapi/reporting/reporting.yaml, ADR-103). */
@RestController
internal class OutdatedReportsController(
    private val outdated: DecideOutdatedReports,
) : OutdatedReportsApi {
    @Requires(ReportingPermissions.AMEND, Purpose.CARE)
    override fun listOutdatedReports(): ResponseEntity<OutdatedReportList> =
        outdated.waiting().let { listed ->
            ResponseEntity.ok(OutdatedReportList(listed.items.map { it.toView() }, listed.more))
        }

    @Requires(ReportingPermissions.AMEND, Purpose.CARE)
    override fun keepReportAsSigned(
        versionId: UUID,
        ifMatch: String,
        keptAsSigned: KeptAsSigned,
    ): ResponseEntity<Unit> {
        outdated.keep(ReportVersionId(versionId), ETags.expectedVersion(ifMatch), keptAsSigned.reason)
        return ResponseEntity.noContent().build()
    }
}

private fun OutdatedReportRow.toView(): OutdatedReportView =
    OutdatedReportView(
        versionId = report.outdated.versionId.value,
        reportId = report.reportId.value,
        visitId = visit.id.value,
        visitNumber = visit.number,
        patientName = visit.patientName,
        patientNumber = visit.patientNumber,
        versionNumber = report.number,
        signedAt = report.signedAt.atUtc(),
        reasons = report.outdated.reasons.map { OutdatedReason.forValue(it.code) },
        foundAt = report.outdated.foundAt.atUtc(),
        version = report.outdated.version,
    )

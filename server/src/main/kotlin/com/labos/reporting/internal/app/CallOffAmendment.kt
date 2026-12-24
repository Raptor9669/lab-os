package com.labos.reporting.internal.app

import com.labos.orders.OrderItems
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.Entitlements
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import com.labos.platform.nowMicros
import com.labos.reporting.ReportId
import com.labos.reporting.internal.ReportingFeatures
import com.labos.reporting.internal.ReportingPermissions
import com.labos.reporting.internal.db.DeliveryRepository
import com.labos.reporting.internal.db.ReportRepository
import com.labos.reporting.internal.db.ReportVersionRepository
import com.labos.reporting.internal.domain.AmendmentChanged
import com.labos.reporting.internal.domain.DeliveryStatus
import com.labos.reporting.internal.domain.ReportModel
import com.labos.reporting.internal.domain.ReportNotBeingAmended
import com.labos.reporting.internal.domain.ReportVersionStatus
import com.labos.reporting.internal.domain.standsAgainst
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.json.JsonMapper
import java.time.Clock

/**
 * Calls off an amendment that turned out to change nothing (REQ-REPT-040, ADR-141): the bench checked
 * the tests sent back and validated the same values. The signed version stands again as it was signed,
 * so no one is sent a second report that says the same.
 */
@Service
internal class CallOffAmendment(
    private val entitlements: Entitlements,
    private val policy: Policy,
    private val reports: ReportRepository,
    private val versions: ReportVersionRepository,
    private val contents: ReportContents,
    private val deliveries: DeliveryRepository,
    private val coSignings: CoSignings,
    private val orderItems: OrderItems,
    private val auditLog: AuditLog,
    private val mapper: JsonMapper,
    private val clock: Clock,
) {
    /** Ends [id]'s amendment; refused once the report would print anything its signed version doesn't. */
    @Transactional
    fun callOff(id: ReportId) {
        entitlements.require(ReportingFeatures.REPORTS)
        policy.require(ReportingPermissions.AMEND, Purpose.CARE)
        val report =
            reports.lock(id)?.takeIf { policy.allows(ReportingPermissions.AMEND, it.siteId) } ?: throw ResourceNotFound("report")
        if (report.amendment == null) throw ReportNotBeingAmended()
        val signed = versions.ofReport(id).last { it.status == ReportVersionStatus.AUTHORISED }
        val content = contents.of(report)
        val printed = versions.modelOf(signed.id)?.let { mapper.readValue(it, ReportModel::class.java) }
        if (printed?.standsAgainst(ReportModel.of(content, preview = false), signed.interim) != true) throw AmendmentChanged()

        val now = clock.nowMicros()
        coSignings.discard(id, now)
        reports.callOffAmendment(id, signed.number.takeIf { signed.interim }, now, report.version)
        val carried = printed.tests.map { it.sampleId to it.name }.toSet()
        orderItems.authorised(
            content.tests.filter { it.validated && (it.result?.sampleId to it.version.name) in carried }.map { it.item.id },
        )
        if (deliveries.ofReport(id).any { it.versionId == signed.id && it.status != DeliveryStatus.FAILED }) {
            orderItems.released(report.visitId)
        }
        auditLog.record(
            AuditEntry(
                "reporting.report.amendment-called-off",
                TrackReports.ENTITY,
                id.value,
                Purpose.CARE,
                mapOf("stands" to signed.id.value),
            ),
        )
    }
}

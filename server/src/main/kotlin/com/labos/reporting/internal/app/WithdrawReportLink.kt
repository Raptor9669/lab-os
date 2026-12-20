package com.labos.reporting.internal.app

import com.labos.orders.VisitId
import com.labos.platform.ActorContext
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import com.labos.platform.nowMicros
import com.labos.reporting.internal.ReportingPermissions
import com.labos.reporting.internal.db.DeliveryRepository
import com.labos.reporting.internal.db.ReportRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.util.UUID

/**
 * Withdraws a link the lab sent for a visit's report (REQ-REPT-029, guide §10.6): one that went to
 * a wrong number, say. The link opens nothing from then on, and an amended report no longer follows
 * it. The report, its other links and the message already sent are as they were.
 */
@Service
internal class WithdrawReportLink(
    private val policy: Policy,
    private val reports: ReportRepository,
    private val deliveries: DeliveryRepository,
    private val auditLog: AuditLog,
    private val clock: Clock,
) {
    /** Withdraws [deliveryId] of [visitId]'s report; withdrawing it again changes nothing. */
    @Transactional
    fun withdraw(
        visitId: VisitId,
        deliveryId: UUID,
    ) {
        policy.require(ReportingPermissions.DELIVER, Purpose.CARE)
        val report =
            reports.findByVisit(visitId)?.takeIf { policy.allows(ReportingPermissions.DELIVER, it.siteId) }
                ?: throw ResourceNotFound("report")
        val delivery = deliveries.find(deliveryId, lock = true)?.takeIf { it.reportId == report.id } ?: throw ResourceNotFound("delivery")
        if (delivery.withdrawnAt != null) return
        val by = checkNotNull(ActorContext.current().userId) { "A member of staff withdraws a link" }
        deliveries.withdraw(delivery.id, clock.nowMicros(), by)
        auditLog.record(
            AuditEntry(
                "reporting.delivery.withdrawn",
                "reporting.delivery",
                delivery.id,
                Purpose.CARE,
                mapOf("report" to report.id.value, "version" to delivery.versionId.value),
            ),
        )
    }
}

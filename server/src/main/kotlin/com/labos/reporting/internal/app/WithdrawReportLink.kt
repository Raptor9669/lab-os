package com.labos.reporting.internal.app

import com.labos.identity.PatientId
import com.labos.identity.Patients
import com.labos.identity.events.PatientContactRemoved
import com.labos.orders.VisitId
import com.labos.platform.ActorContext
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import com.labos.platform.TenantEventListener
import com.labos.platform.UserId
import com.labos.platform.nowMicros
import com.labos.reporting.ReportId
import com.labos.reporting.internal.ReportingPermissions
import com.labos.reporting.internal.db.DeliveryRepository
import com.labos.reporting.internal.db.ReportRepository
import com.labos.reporting.internal.domain.Delivery
import org.springframework.stereotype.Component
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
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
    private val patients: Patients,
    private val handovers: Handovers,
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
        withdraw(delivery, checkNotNull(ActorContext.current().userId) { "A member of staff withdraws a link" })
    }

    /**
     * Withdraws [patient]'s links that went to a number or address [removedBy] took off their record
     * (ADR-140), as the system. A link to one still on it stays.
     */
    @Transactional
    fun contactRemoved(
        patient: PatientId,
        removedBy: UserId,
    ) {
        val onRecord = patients.mobiles(patient).orEmpty().map { it.digits }.toSet() + setOfNotNull(patients.email(patient))
        deliveries.openLinksOf(patient, clock.instant()).filter { it.recipient !in onRecord }.forEach { withdraw(it, removedBy) }
    }

    /** Withdraws every link to [report], the patient's and their doctor's, as [by] voids it (ADR-141). Inside that transaction. */
    @Transactional(propagation = Propagation.MANDATORY)
    fun reportVoided(
        report: ReportId,
        by: UserId,
    ) = deliveries.openLinksOf(report, clock.instant()).forEach { withdraw(it, by) }

    private fun withdraw(
        delivery: Delivery,
        by: UserId,
    ) {
        deliveries.withdraw(delivery.id, clock.nowMicros(), by)
        handovers.linkWithdrawn(delivery)
        auditLog.record(
            AuditEntry(
                "reporting.delivery.withdrawn",
                "reporting.delivery",
                delivery.id,
                Purpose.CARE,
                mapOf("report" to delivery.reportId.value, "version" to delivery.versionId.value),
            ),
        )
    }
}

/** Hears of a number or address taken off a patient's record. */
@Component
internal class PatientContactRemovedListener(
    private val links: WithdrawReportLink,
) {
    @TenantEventListener
    fun on(event: PatientContactRemoved) = links.contactRemoved(event.patientId, event.removedBy)
}

package com.labos.billing.internal.app

import com.labos.billing.internal.db.AdvanceRepository
import com.labos.billing.internal.db.BillRepository
import com.labos.billing.internal.db.RefundRepository
import com.labos.billing.internal.domain.VisitStillBilled
import com.labos.identity.PatientId
import com.labos.identity.Patients
import com.labos.orders.VisitId
import com.labos.orders.VisitMoveCheck
import com.labos.orders.VisitSummary
import com.labos.orders.events.VisitMoved
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.Paise
import com.labos.platform.Purpose
import com.labos.platform.TenantEventListener
import org.springframework.stereotype.Component
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/**
 * What a visit's move to the right patient means for its money (ADR-141). A bill never changes, so one
 * that stands in the wrong name is cancelled to be billed again first (ADR-139). What was paid on it
 * was paid for this visit, so it follows the visit: the new bill, in the right name, takes it.
 */
@Service
internal class MovedVisits(
    private val bills: BillRepository,
    private val refunds: RefundRepository,
    private val advances: AdvanceRepository,
    private val money: DeskMoney,
    private val patients: Patients,
    private val auditLog: AuditLog,
) : VisitMoveCheck {
    /** Holds the site's bills still, so none is made for the visit while it moves. */
    override fun check(visit: VisitSummary) {
        bills.lockSite(visit.siteId)
        if (bills.isBilled(visit.id)) throw VisitStillBilled()
    }

    /** Makes the untouched advances kept from [visit]'s cancelled bills [to]'s. One spent or given back in part stays as it is. */
    @Transactional
    fun moved(
        visit: VisitId,
        from: PatientId,
        to: PatientId,
    ) {
        val kept = advances.movedFrom(bills.ofVisit(visit).map { it.id }).values.filter { it.patientId != to }
        if (kept.isEmpty()) return
        money.lockPayers(listOf(from, to))
        val patient = checkNotNull(patients.demographics(to)) { "A visit moves to a patient the lab has" }
        val ids = kept.map { it.id }
        val spent = advances.spent(ids)
        val refunded = refunds.reserved(ids)
        kept
            .filter { (spent[it.id] ?: Paise.ZERO) == Paise.ZERO && (refunded[it.id] ?: Paise.ZERO) == Paise.ZERO }
            .forEach { advance ->
                advances.moveTo(advance.id, to, patient)
                auditLog.record(
                    AuditEntry(
                        "billing.advance.patient-changed",
                        "billing.advance",
                        advance.id.value,
                        Purpose.BILLING,
                        detail = mapOf("visit" to visit.value, "from" to from.value, "to" to to.value),
                    ),
                )
            }
    }
}

/** Hears from orders of a visit moved to another patient. */
@Component
internal class VisitMovedListener(
    private val visits: MovedVisits,
) {
    @TenantEventListener
    fun on(event: VisitMoved) = visits.moved(event.visitId, event.from, event.to)
}

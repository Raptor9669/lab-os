package com.labos.orders.internal.app

import com.labos.orders.VisitId
import com.labos.orders.events.VisitPatientCorrected
import com.labos.orders.internal.OrdersFeatures
import com.labos.orders.internal.OrdersPermissions
import com.labos.orders.internal.db.PregnancyCorrectionRepository
import com.labos.orders.internal.db.VisitRepository
import com.labos.orders.internal.domain.InvalidPregnancyCorrection
import com.labos.orders.internal.domain.PregnancyCorrection
import com.labos.orders.internal.domain.PregnancyRecord
import com.labos.platform.ActorContext
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.Entitlements
import com.labos.platform.FieldError
import com.labos.platform.Ids
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import com.labos.platform.TenantContext
import com.labos.platform.nowMicros
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/**
 * Correcting what a visit records of a pregnancy (REQ-ORDR-018, ADR-110), such as weeks nobody asked
 * for. Reference ranges by trimester go by it, so the visit's results are read again, as they are
 * when the patient's sex or birth date is corrected (ADR-103).
 */
@Service
internal class CorrectPregnancies(
    private val entitlements: Entitlements,
    private val policy: Policy,
    private val visits: VisitRepository,
    private val corrections: PregnancyCorrectionRepository,
    private val auditLog: AuditLog,
    private val events: ApplicationEventPublisher,
    private val clock: Clock,
) {
    /** Makes [id] say [corrected] from now on, for [reason]. */
    @Transactional
    fun correct(
        id: VisitId,
        corrected: PregnancyRecord,
        reason: String,
    ): PregnancyCorrection {
        entitlements.require(OrdersFeatures.VISITS)
        policy.require(OrdersPermissions.CORRECT_VISITS, Purpose.CARE)
        val visit =
            visits.lock(id)?.takeIf { policy.allows(OrdersPermissions.CORRECT_VISITS, it.siteId) } ?: throw ResourceNotFound("visit")
        val previous = visit.patient.pregnancy
        val cleaned = reason.trim()
        val errors =
            buildList {
                addAll(corrected.problems())
                when {
                    cleaned.isEmpty() -> add(FieldError(REASON, "Required"))
                    cleaned.length > PregnancyCorrection.MAX_REASON -> add(FieldError(REASON, "Size"))
                }
                if (corrected == previous) add(FieldError(PREGNANT, "Unchanged"))
            }
        if (errors.isNotEmpty()) throw InvalidPregnancyCorrection(errors)

        val correction =
            PregnancyCorrection(
                id = Ids.new(),
                visitId = visit.id,
                previous = previous,
                corrected = corrected,
                reason = cleaned,
                correctedBy = checkNotNull(ActorContext.current().userId) { "Staff correct visits" },
                correctedAt = clock.nowMicros(),
            )
        corrections.insert(correction)
        auditLog.record(
            AuditEntry(
                "orders.visit.pregnancy-corrected",
                "orders.visit",
                visit.id.value,
                Purpose.CARE,
                // What was corrected stays with the correction: the trail holds IDs.
                mapOf("correction" to correction.id),
            ),
        )
        events.publishEvent(VisitPatientCorrected(Ids.new(), TenantContext.current(), correction.correctedAt, visit.id, clinical = true))
        return correction
    }

    private companion object {
        const val REASON = "reason"
        const val PREGNANT = "pregnant"
    }
}

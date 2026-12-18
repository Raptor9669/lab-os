package com.labos.orders.internal.app

import com.labos.identity.PractitionerId
import com.labos.identity.Practitioners
import com.labos.orders.VisitId
import com.labos.orders.internal.OrdersFeatures
import com.labos.orders.internal.OrdersPermissions
import com.labos.orders.internal.db.ReferrerCorrectionRepository
import com.labos.orders.internal.db.VisitRepository
import com.labos.orders.internal.domain.InvalidReferrerCorrection
import com.labos.orders.internal.domain.ReferrerCorrection
import com.labos.platform.ActorContext
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.Entitlements
import com.labos.platform.FieldError
import com.labos.platform.Ids
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import com.labos.platform.nowMicros
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/**
 * Correcting who referred a visit's patient (ADR-057, ADR-074): the desk or the lab admin names
 * another practitioner from the lab's index, or nobody, with a reason. The visit names them from
 * then on, and the correction is kept with who was named before. A report not yet signed shows the
 * correction at once; a signed one only once a signatory amends it (ADR-073).
 */
@Service
internal class CorrectReferrers(
    private val entitlements: Entitlements,
    private val policy: Policy,
    private val visits: VisitRepository,
    private val corrections: ReferrerCorrectionRepository,
    private val practitioners: Practitioners,
    private val auditLog: AuditLog,
    private val clock: Clock,
) {
    /** Names [practitioner], or nobody, as [id]'s referring doctor, for [reason]. */
    @Transactional
    fun correct(
        id: VisitId,
        practitioner: PractitionerId?,
        reason: String,
    ): ReferrerCorrection {
        entitlements.require(OrdersFeatures.VISITS)
        policy.require(OrdersPermissions.CORRECT_VISITS, Purpose.CARE)
        val visit =
            visits.lock(id)?.takeIf { policy.allows(OrdersPermissions.CORRECT_VISITS, it.siteId) } ?: throw ResourceNotFound("visit")
        val cleaned = reason.trim()
        val corrected = practitioner?.let(practitioners::referring)
        val errors =
            buildList {
                when {
                    cleaned.isEmpty() -> add(FieldError(REASON, "Required"))
                    cleaned.length > ReferrerCorrection.MAX_REASON -> add(FieldError(REASON, "Size"))
                }
                when {
                    practitioner != null && corrected == null -> add(FieldError(PRACTITIONER, "Unknown"))
                    practitioner == visit.referringDoctor?.id -> add(FieldError(PRACTITIONER, "Unchanged"))
                }
            }
        if (errors.isNotEmpty()) throw InvalidReferrerCorrection(errors)

        val correction =
            ReferrerCorrection(
                id = Ids.new(),
                visitId = visit.id,
                previous = visit.referringDoctor,
                corrected = corrected,
                reason = cleaned,
                correctedBy = checkNotNull(ActorContext.current().userId) { "Staff correct visits" },
                correctedAt = clock.nowMicros(),
            )
        visits.correctReferrer(visit.id, corrected)
        corrections.insert(correction)
        auditLog.record(
            AuditEntry(
                "orders.visit.referrer-corrected",
                "orders.visit",
                visit.id.value,
                Purpose.CARE,
                // The reason stays with the correction: the trail holds IDs.
                mapOf(
                    "correction" to correction.id,
                    "from" to correction.previous?.id?.value,
                    "to" to correction.corrected?.id?.value,
                ),
            ),
        )
        return correction
    }

    private companion object {
        const val REASON = "reason"
        const val PRACTITIONER = "referringPractitionerId"
    }
}

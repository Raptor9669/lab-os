package com.labos.orders.internal.app

import com.labos.identity.PatientId
import com.labos.identity.Patients
import com.labos.identity.Sex
import com.labos.orders.VisitId
import com.labos.orders.VisitMoveCheck
import com.labos.orders.Visits
import com.labos.orders.events.VisitMoved
import com.labos.orders.internal.OrdersFeatures
import com.labos.orders.internal.OrdersPermissions
import com.labos.orders.internal.db.PregnancyCorrectionRepository
import com.labos.orders.internal.db.VisitMoveRepository
import com.labos.orders.internal.db.VisitRepository
import com.labos.orders.internal.domain.InvalidVisitMove
import com.labos.orders.internal.domain.PregnancyCorrection
import com.labos.orders.internal.domain.PregnancyRecord
import com.labos.orders.internal.domain.VisitMove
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
 * Moves a visit made on the wrong patient to the right one (REQ-ORDR-022, ADR-141), for the lab admin
 * or a signatory, whose permission is the approval. The visit goes by the right patient from then on,
 * and its values are read again against them. What other modules hold in the wrong patient's name, a
 * bill or a signed report, is settled first.
 */
@Service
internal class MoveVisit(
    private val entitlements: Entitlements,
    private val policy: Policy,
    private val visits: VisitRepository,
    private val directory: Visits,
    private val moves: VisitMoveRepository,
    private val pregnancies: PregnancyCorrectionRepository,
    private val patients: Patients,
    private val checks: List<VisitMoveCheck>,
    private val auditLog: AuditLog,
    private val events: ApplicationEventPublisher,
    private val clock: Clock,
) {
    /** Moves [id] to [patient], for [reason]. */
    @Transactional
    fun move(
        id: VisitId,
        patient: PatientId,
        reason: String,
    ) {
        entitlements.require(OrdersFeatures.VISITS)
        policy.require(OrdersPermissions.MOVE_VISITS, Purpose.CARE)
        val visit =
            directory.find(id)?.takeIf { policy.allows(OrdersPermissions.MOVE_VISITS, it.siteId) } ?: throw ResourceNotFound("visit")
        val cleaned = reason.trim()
        val problem = patientProblem(visit.patientId, patient)
        val errors =
            buildList {
                when {
                    cleaned.isEmpty() -> add(FieldError(REASON, "Required"))
                    cleaned.length > VisitMove.MAX_REASON -> add(FieldError(REASON, "Size"))
                }
                if (problem != null) add(FieldError(PATIENT, problem))
            }
        if (errors.isNotEmpty()) throw InvalidVisitMove(errors)
        // The bill's and the report's locks come before the visit's, as when a bill or a report changes its visit.
        checks.forEach { it.check(visit) }
        val locked = checkNotNull(visits.lock(id, items = true)) { "The visit was just read" }
        if (locked.patientId != visit.patientId) throw InvalidVisitMove(listOf(FieldError(PATIENT, "Unchanged")))

        val demographics = checkNotNull(patients.demographics(patient)) { "The patient was just read" }
        val by = checkNotNull(ActorContext.current().userId) { "Staff move visits" }
        val now = clock.nowMicros()
        val move = VisitMove(Ids.new(), id, locked.patientId, locked.patient.number, patient, cleaned, by, now)
        moves.apply(move, demographics)
        // What the desk was told of a pregnancy can't be of a patient who isn't female.
        if (locked.patient.pregnancy.pregnant == true && demographics.sex != Sex.FEMALE) {
            val unasked = PregnancyRecord(pregnant = null, weeks = null)
            pregnancies.insert(PregnancyCorrection(Ids.new(), id, locked.patient.pregnancy, unasked, cleaned, by, now))
        }
        auditLog.record(
            AuditEntry(
                "orders.visit.moved",
                "orders.visit",
                id.value,
                Purpose.CARE,
                // The reason stays with the move: the trail holds IDs.
                mapOf("from" to move.from.value, "to" to move.to.value),
            ),
        )
        events.publishEvent(VisitMoved(Ids.new(), TenantContext.current(), now, id, move.from, move.to))
    }

    /** Why the visit of [current] can't move to [chosen]; null when it can. */
    private fun patientProblem(
        current: PatientId,
        chosen: PatientId,
    ): String? {
        val records = patients.records(chosen) ?: return "Unknown"
        return when {
            current in records.all -> "Unchanged"
            records.kept != chosen -> "Merged"
            else -> null
        }
    }

    private companion object {
        const val REASON = "reason"
        const val PATIENT = "patientId"
    }
}

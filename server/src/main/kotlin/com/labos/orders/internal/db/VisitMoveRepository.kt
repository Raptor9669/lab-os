package com.labos.orders.internal.db

import com.labos.identity.PatientDemographics
import com.labos.identity.PatientId
import com.labos.orders.VisitId
import com.labos.orders.internal.db.jooq.Tables.VISIT
import com.labos.orders.internal.db.jooq.Tables.VISIT_MOVE
import com.labos.orders.internal.db.jooq.tables.records.VisitMoveRecord
import com.labos.orders.internal.domain.VisitMove
import com.labos.platform.TenantContext
import com.labos.platform.UserId
import com.labos.platform.atUtc
import org.jooq.DSLContext
import org.springframework.stereotype.Repository

/** The visits of the current lab moved from a wrong patient to the right one (ADR-141). */
@Repository
internal class VisitMoveRepository(
    private val dsl: DSLContext,
    private val visitPatients: VisitPatientRepository,
) {
    /** Makes the visit [move] is of [patient]'s, going by their details as they stand, and keeps the move. */
    fun apply(
        move: VisitMove,
        patient: PatientDemographics,
    ) {
        dsl
            .insertInto(VISIT_MOVE)
            .set(VISIT_MOVE.ID, move.id)
            .set(VISIT_MOVE.TENANT_ID, TenantContext.current().value)
            .set(VISIT_MOVE.VISIT_ID, move.visitId.value)
            .set(VISIT_MOVE.FROM_PATIENT_ID, move.from.value)
            .set(VISIT_MOVE.FROM_PATIENT_NUMBER, move.fromNumber)
            .set(VISIT_MOVE.TO_PATIENT_ID, move.to.value)
            .set(VISIT_MOVE.REASON, move.reason)
            .set(VISIT_MOVE.MOVED_AT, move.movedAt.atUtc())
            .set(VISIT_MOVE.MOVED_BY, move.movedBy.value)
            .execute()
        dsl
            .update(VISIT)
            .set(VISIT.PATIENT_ID, move.to.value)
            .set(VISIT.PATIENT_NUMBER, patient.number)
            .where(VISIT.ID.eq(move.visitId.value))
            .execute()
        visitPatients.goBy(move.visitId, patient, move.movedAt)
    }

    /** [visit]'s moves, the first first. */
    fun ofVisit(visit: VisitId): List<VisitMove> =
        dsl
            .selectFrom(VISIT_MOVE)
            .where(VISIT_MOVE.VISIT_ID.eq(visit.value))
            .orderBy(VISIT_MOVE.MOVED_AT, VISIT_MOVE.ID)
            .fetch(::toMove)

    private fun toMove(record: VisitMoveRecord): VisitMove =
        VisitMove(
            id = record.id,
            visitId = VisitId(record.visitId),
            from = PatientId(record.fromPatientId),
            fromNumber = record.fromPatientNumber,
            to = PatientId(record.toPatientId),
            reason = record.reason,
            movedBy = UserId(record.movedBy),
            movedAt = record.movedAt.toInstant(),
        )
}

package com.labos.orders.internal.domain

import com.labos.identity.PatientId
import com.labos.orders.VisitId
import com.labos.platform.FieldError
import com.labos.platform.InvalidInput
import com.labos.platform.UserId
import java.time.Instant
import java.util.UUID

/** A visit moved from the patient it was made on by mistake to the right one (ADR-141). */
internal data class VisitMove(
    val id: UUID,
    val visitId: VisitId,
    val from: PatientId,
    val fromNumber: String,
    val to: PatientId,
    val reason: String,
    val movedBy: UserId,
    val movedAt: Instant,
) {
    init {
        require(from != to) { "A visit moves to another patient" }
        require(reason.isNotBlank() && reason.length <= MAX_REASON) { "A move has a reason" }
    }

    override fun toString(): String = "VisitMove($id)"

    companion object {
        const val MAX_REASON = 500
    }
}

/** A move that can't be made as asked, each reason at the field it concerns. */
internal class InvalidVisitMove(
    errors: List<FieldError>,
) : InvalidInput("ORDERS_VISIT_MOVE_INVALID", "The visit can't be moved as asked", errors)

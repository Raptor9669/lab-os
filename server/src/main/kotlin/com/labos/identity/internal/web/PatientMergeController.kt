package com.labos.identity.internal.web

import com.labos.identity.PatientId
import com.labos.identity.internal.IdentityPermissions
import com.labos.identity.internal.app.MergeDetails
import com.labos.identity.internal.app.PatientMerges
import com.labos.identity.internal.domain.MergeForm
import com.labos.identity.internal.domain.PatientMergeId
import com.labos.identity.internal.domain.PatientSummary
import com.labos.identity.internal.web.api.MergesApi
import com.labos.identity.internal.web.api.model.MergeParty
import com.labos.identity.internal.web.api.model.MergeUndo
import com.labos.identity.internal.web.api.model.NewPatientMerge
import com.labos.identity.internal.web.api.model.PatientMerge
import com.labos.identity.internal.web.api.model.PatientMergeList
import com.labos.platform.Idempotency
import com.labos.platform.IdempotentResponse
import com.labos.platform.Purpose
import com.labos.platform.Requires
import com.labos.platform.atUtc
import com.labos.platform.execute
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

/** Duplicate records merged into the one kept, and undone (contract: contracts/openapi/identity/identity.yaml, ADR-059). */
@RestController
internal class PatientMergeController(
    private val merges: PatientMerges,
    private val idempotency: Idempotency,
) : MergesApi {
    @Requires(IdentityPermissions.VIEW, Purpose.CARE)
    override fun listPatientMerges(patientId: UUID): ResponseEntity<PatientMergeList> =
        ResponseEntity.ok(PatientMergeList(merges.into(PatientId(patientId)).map { it.toView() }))

    @Requires(IdentityPermissions.MERGE, Purpose.CARE)
    override fun mergePatients(
        idempotencyKey: UUID,
        newPatientMerge: NewPatientMerge,
    ): ResponseEntity<PatientMerge> =
        idempotency
            .execute(idempotencyKey, MERGE_OPERATION, newPatientMerge) {
                val form =
                    MergeForm(PatientId(newPatientMerge.keptPatientId), PatientId(newPatientMerge.mergedPatientId), newPatientMerge.reason)
                IdempotentResponse.created(merges.merge(form).toView())
            }.toResponseEntity()

    @Requires(IdentityPermissions.MERGE, Purpose.CARE)
    override fun undoPatientMerge(
        mergeId: UUID,
        mergeUndo: MergeUndo,
    ): ResponseEntity<PatientMerge> = ResponseEntity.ok(merges.undo(PatientMergeId(mergeId), mergeUndo.reason).toView())

    private fun MergeDetails.toView(): PatientMerge =
        PatientMerge(
            id = merge.id.value,
            kept = kept.toParty(),
            merged = merged.toParty(),
            reason = merge.reason,
            mergedAt = merge.mergedAt.atUtc(),
            mergedByName = mergedByName,
            undoneAt = merge.undoing?.at?.atUtc(),
            undoneByName = undoneByName,
            undoReason = merge.undoing?.reason,
        )

    private fun PatientSummary.toParty(): MergeParty = MergeParty(id.value, number.value, fullName)

    private companion object {
        const val MERGE_OPERATION = "identity.patient.merge"
    }
}

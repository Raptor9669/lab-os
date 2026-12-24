package com.labos.platform.internal.web

import com.labos.platform.Idempotency
import com.labos.platform.IdempotentResponse
import com.labos.platform.Purpose
import com.labos.platform.Requires
import com.labos.platform.RestrictedKind
import com.labos.platform.atUtc
import com.labos.platform.execute
import com.labos.platform.internal.PlatformPermissions
import com.labos.platform.internal.app.EmergencyAccessDetails
import com.labos.platform.internal.app.EmergencyAccesses
import com.labos.platform.internal.web.api.EmergencyAccessApi
import com.labos.platform.internal.web.api.model.EmergencyAccess
import com.labos.platform.internal.web.api.model.EmergencyAccessList
import com.labos.platform.internal.web.api.model.EmergencyAccessReview
import com.labos.platform.internal.web.api.model.NewEmergencyAccess
import com.labos.platform.internal.web.api.model.RestrictedRecordKind
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

/** Emergency access to restricted records, and its review (contract: contracts/openapi/platform/platform.yaml, ADR-116). */
@RestController
internal class EmergencyAccessController(
    private val accesses: EmergencyAccesses,
    private val idempotency: Idempotency,
) : EmergencyAccessApi {
    @Requires(PlatformPermissions.REVIEW_EMERGENCY_ACCESS, Purpose.STATUTORY)
    override fun listEmergencyAccesses(): ResponseEntity<EmergencyAccessList> =
        accesses.all().let { listed ->
            ResponseEntity.ok(EmergencyAccessList(listed.items.map { it.toView() }, listed.more))
        }

    @Requires(PlatformPermissions.OPEN_IN_EMERGENCY)
    override fun openInEmergency(
        idempotencyKey: UUID,
        newEmergencyAccess: NewEmergencyAccess,
    ): ResponseEntity<EmergencyAccess> =
        idempotency
            .execute(idempotencyKey, OPEN_OPERATION, newEmergencyAccess) {
                val kind = checkNotNull(RestrictedKind.fromCode(newEmergencyAccess.recordKind.value))
                IdempotentResponse.created(accesses.open(kind, newEmergencyAccess.recordId, newEmergencyAccess.reason).toView())
            }.toResponseEntity()

    @Requires(PlatformPermissions.REVIEW_EMERGENCY_ACCESS, Purpose.STATUTORY)
    override fun reviewEmergencyAccess(
        accessId: UUID,
        emergencyAccessReview: EmergencyAccessReview,
    ): ResponseEntity<EmergencyAccess> =
        ResponseEntity.ok(accesses.review(accessId, emergencyAccessReview.justified, emergencyAccessReview.note).toView())

    private fun EmergencyAccessDetails.toView(): EmergencyAccess =
        EmergencyAccess(
            id = access.id,
            recordKind = RestrictedRecordKind.forValue(access.kind.code),
            recordId = access.recordId,
            visitNumber = access.visitNumber,
            reason = access.reason,
            openedAt = access.openedAt.atUtc(),
            expiresAt = access.expiresAt.atUtc(),
            reviewable = reviewable,
            openedByName = openedByName,
            reviewedAt = access.review?.at?.atUtc(),
            reviewedByName = reviewedByName,
            justified = access.review?.justified,
            reviewNote = access.review?.note,
        )

    private companion object {
        const val OPEN_OPERATION = "platform.emergency-access.open"
    }
}

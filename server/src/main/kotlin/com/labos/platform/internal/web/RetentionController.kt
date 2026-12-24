package com.labos.platform.internal.web

import com.labos.platform.Idempotency
import com.labos.platform.IdempotentResponse
import com.labos.platform.Purpose
import com.labos.platform.Requires
import com.labos.platform.RetentionEntry
import com.labos.platform.atUtc
import com.labos.platform.execute
import com.labos.platform.internal.PlatformPermissions
import com.labos.platform.internal.app.LegalHoldDetails
import com.labos.platform.internal.app.LegalHoldForm
import com.labos.platform.internal.app.LegalHolds
import com.labos.platform.internal.retention.RetentionRun
import com.labos.platform.internal.web.api.RetentionApi
import com.labos.platform.internal.web.api.model.LegalHold
import com.labos.platform.internal.web.api.model.LegalHoldList
import com.labos.platform.internal.web.api.model.LegalHoldRelease
import com.labos.platform.internal.web.api.model.NewLegalHold
import com.labos.platform.internal.web.api.model.RetentionRunKind
import com.labos.platform.internal.web.api.model.RetentionScheduleEntry
import com.labos.platform.internal.web.api.model.RetentionStanding
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.RestController
import java.util.UUID
import com.labos.platform.internal.web.api.model.RetentionRun as RetentionRunView

/** Legal holds and how the retention schedule stands (contract: contracts/openapi/platform/platform.yaml, ADR-115). */
@RestController
internal class RetentionController(
    private val holds: LegalHolds,
    private val idempotency: Idempotency,
) : RetentionApi {
    @Requires(PlatformPermissions.MANAGE_RETENTION, Purpose.STATUTORY)
    override fun getRetentionStanding(): ResponseEntity<RetentionStanding> {
        val standing = holds.standing()
        return ResponseEntity.ok(
            RetentionStanding(
                schedule = standing.entries.map { it.toView() },
                deleting = standing.deleting,
                latestRun = standing.latestRun?.toView(),
            ),
        )
    }

    @Requires(PlatformPermissions.MANAGE_RETENTION, Purpose.STATUTORY)
    override fun listLegalHolds(): ResponseEntity<LegalHoldList> = ResponseEntity.ok(LegalHoldList(holds.all().map { it.toView() }))

    @Requires(PlatformPermissions.MANAGE_RETENTION, Purpose.STATUTORY)
    override fun placeLegalHold(
        idempotencyKey: UUID,
        newLegalHold: NewLegalHold,
    ): ResponseEntity<LegalHold> =
        idempotency
            .execute(idempotencyKey, PLACE_OPERATION, newLegalHold) {
                val form =
                    LegalHoldForm(newLegalHold.patientId, newLegalHold.scheduleKey, newLegalHold.reason, newLegalHold.reference)
                IdempotentResponse.created(holds.place(form).toView())
            }.toResponseEntity()

    @Requires(PlatformPermissions.MANAGE_RETENTION, Purpose.STATUTORY)
    override fun releaseLegalHold(
        holdId: UUID,
        legalHoldRelease: LegalHoldRelease,
    ): ResponseEntity<LegalHold> = ResponseEntity.ok(holds.release(holdId, legalHoldRelease.reason).toView())

    private fun RetentionEntry.toView(): RetentionScheduleEntry =
        RetentionScheduleEntry(key = key, confirmed = confirmed, record = record, period = period, basis = basis)

    private fun RetentionRun.toView(): RetentionRunView =
        RetentionRunView(
            finishedAt = finishedAt.atUtc(),
            deleting = deleting,
            kinds = kinds.map { RetentionRunKind(it.kind, it.scheduleKey, it.pastPeriod, it.held, it.deleted) },
        )

    private fun LegalHoldDetails.toView(): LegalHold =
        LegalHold(
            id = hold.id,
            reason = hold.reason,
            placedAt = hold.placedAt.atUtc(),
            patientId = hold.patientId,
            patientNumber = patientNumber,
            scheduleKey = hold.scheduleKey,
            reference = hold.reference,
            placedByName = placedByName,
            releasedAt = hold.release?.at?.atUtc(),
            releasedByName = releasedByName,
            releaseReason = hold.release?.reason,
        )

    private companion object {
        const val PLACE_OPERATION = "platform.legal-hold.place"
    }
}

package com.labos.platform.internal.web

import com.labos.platform.Idempotency
import com.labos.platform.IdempotentResponse
import com.labos.platform.Purpose
import com.labos.platform.Requires
import com.labos.platform.UserId
import com.labos.platform.atUtc
import com.labos.platform.execute
import com.labos.platform.internal.PlatformPermissions
import com.labos.platform.internal.app.StaffRegistrationLine
import com.labos.platform.internal.app.StaffRegistrations
import com.labos.platform.internal.app.StaffTraining
import com.labos.platform.internal.app.TrainingDone
import com.labos.platform.internal.web.api.StaffRegistrationsApi
import com.labos.platform.internal.web.api.model.NewTraining
import com.labos.platform.internal.web.api.model.RegistrationStanding
import com.labos.platform.internal.web.api.model.StaffRegistration
import com.labos.platform.internal.web.api.model.StaffRegistrationList
import com.labos.platform.internal.web.api.model.StandingRegistration
import com.labos.platform.internal.web.api.model.Training
import com.labos.platform.internal.web.api.model.TrainingRecord
import com.labos.platform.internal.web.api.model.TrainingStrikeOut
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

/** Staff registrations and training (contract: contracts/openapi/platform/platform.yaml, ADR-117). */
@RestController
internal class StaffRegistrationsController(
    private val registrations: StaffRegistrations,
    private val idempotency: Idempotency,
) : StaffRegistrationsApi {
    @Requires(PlatformPermissions.VIEW_STAFF, Purpose.STATUTORY)
    override fun listStaffRegistrations(): ResponseEntity<StaffRegistrationList> =
        ResponseEntity.ok(StaffRegistrationList(registrations.all().map { it.toView() }, StaffRegistrations.MINUTES_NEEDED))

    @Requires(PlatformPermissions.VIEW_STAFF, Purpose.STATUTORY)
    override fun getStaffTraining(userId: UUID): ResponseEntity<TrainingRecord> {
        val record = registrations.trainingOf(UserId(userId))
        return ResponseEntity.ok(
            TrainingRecord(record.items.map { it.toView(record.names) }, record.minutesInYear, StaffRegistrations.MINUTES_NEEDED),
        )
    }

    @Requires(PlatformPermissions.MANAGE_STAFF, Purpose.STATUTORY)
    override fun recordStaffTraining(
        userId: UUID,
        idempotencyKey: UUID,
        newTraining: NewTraining,
    ): ResponseEntity<Training> =
        idempotency
            .execute(idempotencyKey, RECORD_OPERATION, listOf(userId, newTraining)) {
                val done = TrainingDone(newTraining.title, newTraining.provider, newTraining.completedOn, newTraining.minutes)
                IdempotentResponse.created(view(registrations.recordTraining(UserId(userId), done)))
            }.toResponseEntity()

    @Requires(PlatformPermissions.MANAGE_STAFF, Purpose.STATUTORY)
    override fun strikeOutStaffTraining(
        userId: UUID,
        trainingId: UUID,
        trainingStrikeOut: TrainingStrikeOut,
    ): ResponseEntity<Training> =
        ResponseEntity.ok(view(registrations.strikeOut(UserId(userId), trainingId, trainingStrikeOut.reason)))

    private fun view(training: StaffTraining): Training = training.toView(registrations.namesFor(listOf(training)))

    private fun StaffRegistrationLine.toView(): StaffRegistration =
        StaffRegistration(
            userId = userId.value,
            displayName = name,
            technologist = technologist,
            minutesInYear = minutesInYear,
            council = council?.toView(),
            ncahp = ncahp?.toView(),
        )

    private fun StaffRegistrationLine.Registration.toView(): StandingRegistration =
        StandingRegistration(RegistrationStanding.forValue(standing.code), validUntil)

    private fun StaffTraining.toView(names: Map<UserId, String>): Training =
        Training(
            id = id,
            title = done.title,
            provider = done.provider,
            completedOn = done.completedOn,
            minutes = done.minutes,
            recordedAt = recordedAt.atUtc(),
            recordedByName = names[recordedBy],
            struckOutAt = struck?.at?.atUtc(),
            struckOutByName = struck?.let { names[it.by] },
            struckOutReason = struck?.reason,
        )

    private companion object {
        const val RECORD_OPERATION = "platform.staff-training.record"
    }
}

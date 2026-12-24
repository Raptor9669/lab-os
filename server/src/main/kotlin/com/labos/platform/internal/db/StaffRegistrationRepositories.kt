package com.labos.platform.internal.db

import com.labos.platform.TenantContext
import com.labos.platform.UserId
import com.labos.platform.atUtc
import com.labos.platform.internal.app.NcahpRegistration
import com.labos.platform.internal.app.StaffTraining
import com.labos.platform.internal.app.TrainingDone
import com.labos.platform.internal.db.jooq.Tables.APP_USER
import com.labos.platform.internal.db.jooq.Tables.NCAHP_REGISTRATION
import com.labos.platform.internal.db.jooq.Tables.STAFF_TRAINING
import com.labos.platform.internal.db.jooq.tables.records.StaffTrainingRecord
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import java.time.LocalDate
import java.time.OffsetDateTime
import java.util.UUID

/** The current lab's technologist registrations (ADR-117), one a staff member. */
@Repository
internal class NcahpRegistrationRepository(
    private val dsl: DSLContext,
) {
    fun findAll(users: Collection<UserId>): Map<UserId, NcahpRegistration> =
        dsl
            .selectFrom(NCAHP_REGISTRATION)
            .where(NCAHP_REGISTRATION.USER_ID.`in`(users.map { it.value }))
            .fetch()
            .associate { UserId(it.userId) to NcahpRegistration(it.number, it.validUntil) }

    fun save(
        user: UserId,
        registration: NcahpRegistration,
        at: OffsetDateTime,
        by: UUID?,
    ) {
        dsl
            .insertInto(NCAHP_REGISTRATION)
            .set(NCAHP_REGISTRATION.TENANT_ID, TenantContext.current().value)
            .set(NCAHP_REGISTRATION.USER_ID, user.value)
            .set(NCAHP_REGISTRATION.NUMBER, registration.number)
            .set(NCAHP_REGISTRATION.VALID_UNTIL, registration.validUntil)
            .set(NCAHP_REGISTRATION.UPDATED_AT, at)
            .set(NCAHP_REGISTRATION.UPDATED_BY, by)
            .onConflict(NCAHP_REGISTRATION.TENANT_ID, NCAHP_REGISTRATION.USER_ID)
            .doUpdate()
            .set(NCAHP_REGISTRATION.NUMBER, registration.number)
            .set(NCAHP_REGISTRATION.VALID_UNTIL, registration.validUntil)
            .set(NCAHP_REGISTRATION.UPDATED_AT, at)
            .set(NCAHP_REGISTRATION.UPDATED_BY, by)
            .execute()
    }
}

/** The training the current lab's staff have done (ADR-117), which is only added and struck out. */
@Repository
internal class StaffTrainingRepository(
    private val dsl: DSLContext,
) {
    fun insert(training: StaffTraining) {
        dsl
            .insertInto(STAFF_TRAINING)
            .set(STAFF_TRAINING.ID, training.id)
            .set(STAFF_TRAINING.TENANT_ID, TenantContext.current().value)
            .set(STAFF_TRAINING.USER_ID, training.userId.value)
            .set(STAFF_TRAINING.TITLE, training.done.title)
            .set(STAFF_TRAINING.PROVIDER, training.done.provider)
            .set(STAFF_TRAINING.COMPLETED_ON, training.done.completedOn)
            .set(STAFF_TRAINING.MINUTES, training.done.minutes)
            .set(STAFF_TRAINING.RECORDED_AT, training.recordedAt.atUtc())
            .set(STAFF_TRAINING.RECORDED_BY, training.recordedBy.value)
            .execute()
    }

    /** [user]'s training, the latest first, at most [limit]. */
    fun of(
        user: UserId,
        limit: Int,
    ): List<StaffTraining> =
        dsl
            .selectFrom(STAFF_TRAINING)
            .where(STAFF_TRAINING.USER_ID.eq(user.value))
            .orderBy(STAFF_TRAINING.COMPLETED_ON.desc(), STAFF_TRAINING.ID.desc())
            .limit(limit)
            .fetch()
            .map(::toTraining)

    fun findForUpdate(
        user: UserId,
        id: UUID,
    ): StaffTraining? =
        dsl
            .selectFrom(STAFF_TRAINING)
            .where(STAFF_TRAINING.ID.eq(id))
            .and(STAFF_TRAINING.USER_ID.eq(user.value))
            .forUpdate()
            .fetchOne()
            ?.let(::toTraining)

    fun strikeOut(
        id: UUID,
        strike: StaffTraining.Strike,
    ) {
        dsl
            .update(STAFF_TRAINING)
            .set(STAFF_TRAINING.STRUCK_AT, strike.at.atUtc())
            .set(STAFF_TRAINING.STRUCK_BY, strike.by.value)
            .set(STAFF_TRAINING.STRUCK_REASON, strike.reason)
            .where(STAFF_TRAINING.ID.eq(id))
            .execute()
    }

    /** The minutes of training each of [users] completed after [after] and by [until], struck-out entries left out. */
    fun minutes(
        users: Collection<UserId>,
        after: LocalDate,
        until: LocalDate,
    ): Map<UserId, Int> {
        val total = DSL.sum(STAFF_TRAINING.MINUTES)
        return dsl
            .select(STAFF_TRAINING.USER_ID, total)
            .from(STAFF_TRAINING)
            .where(STAFF_TRAINING.USER_ID.`in`(users.map { it.value }))
            .and(STAFF_TRAINING.STRUCK_AT.isNull)
            .and(STAFF_TRAINING.COMPLETED_ON.gt(after))
            .and(STAFF_TRAINING.COMPLETED_ON.le(until))
            .groupBy(STAFF_TRAINING.USER_ID)
            .fetch()
            .associate { UserId(it.value1()) to it.value2().toInt() }
    }

    /** Every active account and its name, in name order. */
    fun activeStaff(): List<Pair<UserId, String>> =
        dsl
            .select(APP_USER.ID, APP_USER.DISPLAY_NAME)
            .from(APP_USER)
            .where(APP_USER.STATUS.eq(UserStatus.ACTIVE.code))
            .orderBy(APP_USER.DISPLAY_NAME, APP_USER.ID)
            .fetch { UserId(it.value1()) to it.value2() }

    private fun toTraining(record: StaffTrainingRecord): StaffTraining =
        StaffTraining(
            id = record.id,
            userId = UserId(record.userId),
            done = TrainingDone(record.title, record.provider, record.completedOn, record.minutes),
            recordedAt = record.recordedAt.toInstant(),
            recordedBy = UserId(record.recordedBy),
            struck =
                record.struckAt?.let {
                    StaffTraining.Strike(it.toInstant(), UserId(checkNotNull(record.struckBy)), checkNotNull(record.struckReason))
                },
        )
}

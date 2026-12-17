package com.labos.platform.internal.db

import com.labos.platform.SiteId
import com.labos.platform.TenantContext
import com.labos.platform.UserId
import com.labos.platform.atUtc
import com.labos.platform.internal.db.jooq.Tables.APP_USER
import com.labos.platform.internal.db.jooq.Tables.DEVICE_SHIFT
import com.labos.platform.internal.db.jooq.Tables.SHARED_DEVICE
import com.labos.platform.internal.db.jooq.tables.records.DeviceShiftRecord
import com.labos.platform.internal.db.jooq.tables.records.SharedDeviceRecord
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import java.time.Instant
import java.util.UUID

/** The current tenant's shared PCs (ADR-060). Row-level security limits every query to that tenant. */
@Repository
internal class SharedDeviceRepository(
    private val dsl: DSLContext,
) {
    fun insert(
        id: UUID,
        site: SiteId,
        name: String,
        tokenHash: String,
        at: Instant,
        by: UserId?,
    ) {
        dsl
            .insertInto(SHARED_DEVICE)
            .set(SHARED_DEVICE.ID, id)
            .set(SHARED_DEVICE.TENANT_ID, TenantContext.current().value)
            .set(SHARED_DEVICE.SITE_ID, site.value)
            .set(SHARED_DEVICE.NAME, name)
            .set(SHARED_DEVICE.TOKEN_HASH, tokenHash)
            .set(SHARED_DEVICE.ENROLLED_AT, at.atUtc())
            .set(SHARED_DEVICE.ENROLLED_BY, by?.value)
            .execute()
    }

    fun find(id: UUID): SharedDeviceRecord? = dsl.selectFrom(SHARED_DEVICE).where(SHARED_DEVICE.ID.eq(id)).fetchOne()

    /**
     * The PC whose cookie holds the token hashed to [tokenHash], unless it was retired; [lock] holds
     * its row until the transaction ends, so the shifts on it change one at a time.
     */
    fun inUseWithToken(
        tokenHash: String,
        lock: Boolean,
    ): SharedDeviceRecord? {
        val query =
            dsl
                .selectFrom(SHARED_DEVICE)
                .where(SHARED_DEVICE.TOKEN_HASH.eq(tokenHash))
                .and(SHARED_DEVICE.RETIRED_AT.isNull)
        return if (lock) query.forUpdate().fetchOne() else query.fetchOne()
    }

    /** The PCs not retired, newest first. */
    fun inUse(): List<SharedDeviceRecord> =
        dsl
            .selectFrom(SHARED_DEVICE)
            .where(SHARED_DEVICE.RETIRED_AT.isNull)
            .orderBy(SHARED_DEVICE.ENROLLED_AT.desc(), SHARED_DEVICE.ID)
            .fetch()

    fun replaceToken(
        id: UUID,
        tokenHash: String,
    ) {
        dsl
            .update(SHARED_DEVICE)
            .set(SHARED_DEVICE.TOKEN_HASH, tokenHash)
            .where(SHARED_DEVICE.ID.eq(id))
            .execute()
    }

    fun retire(
        id: UUID,
        at: Instant,
        by: UserId?,
    ) {
        dsl
            .update(SHARED_DEVICE)
            .set(SHARED_DEVICE.RETIRED_AT, at.atUtc())
            .set(SHARED_DEVICE.RETIRED_BY, by?.value)
            .where(SHARED_DEVICE.ID.eq(id))
            .and(SHARED_DEVICE.RETIRED_AT.isNull)
            .execute()
    }
}

/** Someone on shift at a PC, with the name the lock screen shows. */
internal data class OpenShift(
    val shift: DeviceShiftRecord,
    val displayName: String,
)

/**
 * The current tenant's shifts on shared PCs (ADR-060). A shift is open from its start until it is
 * ended or its time runs out; one with no end recorded but past its time opens nothing.
 */
@Repository
internal class DeviceShiftRepository(
    private val dsl: DSLContext,
) {
    @Suppress("LongParameterList") // One column each, written once.
    fun insert(
        id: UUID,
        device: UUID,
        user: UserId,
        pinHash: String,
        signedInAt: Instant,
        endsAt: Instant,
    ) {
        dsl
            .insertInto(DEVICE_SHIFT)
            .set(DEVICE_SHIFT.ID, id)
            .set(DEVICE_SHIFT.TENANT_ID, TenantContext.current().value)
            .set(DEVICE_SHIFT.DEVICE_ID, device)
            .set(DEVICE_SHIFT.USER_ID, user.value)
            .set(DEVICE_SHIFT.PIN_HASH, pinHash)
            .set(DEVICE_SHIFT.SIGNED_IN_AT, signedInAt.atUtc())
            .set(DEVICE_SHIFT.ENDS_AT, endsAt.atUtc())
            .execute()
    }

    /** The open shifts at [device] of people whose accounts are active, by name. */
    fun openAt(
        device: UUID,
        now: Instant,
    ): List<OpenShift> =
        dsl
            .select(DEVICE_SHIFT.asterisk(), APP_USER.DISPLAY_NAME)
            .from(DEVICE_SHIFT)
            .join(APP_USER)
            .on(APP_USER.TENANT_ID.eq(DEVICE_SHIFT.TENANT_ID))
            .and(APP_USER.ID.eq(DEVICE_SHIFT.USER_ID))
            .where(open(now))
            .and(DEVICE_SHIFT.DEVICE_ID.eq(device))
            .and(APP_USER.STATUS.eq(UserStatus.ACTIVE.code))
            .orderBy(APP_USER.DISPLAY_NAME, DEVICE_SHIFT.ID)
            .fetch { OpenShift(it.into(DEVICE_SHIFT), it.get(APP_USER.DISPLAY_NAME)) }

    /** How many people are on shift at each of [devices]; a PC with nobody is left out. */
    fun openCounts(
        devices: Collection<UUID>,
        now: Instant,
    ): Map<UUID, Int> =
        dsl
            .select(DEVICE_SHIFT.DEVICE_ID, DSL.count())
            .from(DEVICE_SHIFT)
            .where(open(now))
            .and(DEVICE_SHIFT.DEVICE_ID.`in`(devices))
            .groupBy(DEVICE_SHIFT.DEVICE_ID)
            .fetchMap(DEVICE_SHIFT.DEVICE_ID, DSL.count())

    /** [user]'s open shift at [device], if they have one. */
    fun openOf(
        device: UUID,
        user: UserId,
        now: Instant,
    ): DeviceShiftRecord? =
        dsl
            .selectFrom(DEVICE_SHIFT)
            .where(open(now))
            .and(DEVICE_SHIFT.DEVICE_ID.eq(device))
            .and(DEVICE_SHIFT.USER_ID.eq(user.value))
            .fetchOne()

    /** The open shift [id] at [device], locked until the transaction ends, so PIN tries never race. */
    fun lockOpen(
        id: UUID,
        device: UUID,
        now: Instant,
    ): DeviceShiftRecord? =
        dsl
            .selectFrom(DEVICE_SHIFT)
            .where(open(now))
            .and(DEVICE_SHIFT.ID.eq(id))
            .and(DEVICE_SHIFT.DEVICE_ID.eq(device))
            .forUpdate()
            .fetchOne()

    /** Ends [user]'s shift at [device], open or run out, so another can start; the one ended, if any. */
    fun endOf(
        device: UUID,
        user: UserId,
        at: Instant,
    ): UUID? =
        dsl
            .update(DEVICE_SHIFT)
            .set(DEVICE_SHIFT.ENDED_AT, at.atUtc())
            .where(DEVICE_SHIFT.ENDED_AT.isNull)
            .and(DEVICE_SHIFT.DEVICE_ID.eq(device))
            .and(DEVICE_SHIFT.USER_ID.eq(user.value))
            .returning(DEVICE_SHIFT.ID)
            .fetchOne()
            ?.id

    /** Ends every shift at [device]. */
    fun endAllAt(
        device: UUID,
        at: Instant,
    ) {
        dsl
            .update(DEVICE_SHIFT)
            .set(DEVICE_SHIFT.ENDED_AT, at.atUtc())
            .where(DEVICE_SHIFT.ENDED_AT.isNull)
            .and(DEVICE_SHIFT.DEVICE_ID.eq(device))
            .execute()
    }

    /** Records a shift's wrong PINs so far, locking it at [lockedAt] when that is the last allowed. */
    fun recordTries(
        id: UUID,
        failedAttempts: Int,
        lockedAt: Instant?,
    ) {
        dsl
            .update(DEVICE_SHIFT)
            .set(DEVICE_SHIFT.FAILED_ATTEMPTS, failedAttempts)
            .set(DEVICE_SHIFT.LOCKED_AT, lockedAt?.atUtc())
            .where(DEVICE_SHIFT.ID.eq(id))
            .execute()
    }

    private fun open(now: Instant) = DEVICE_SHIFT.ENDED_AT.isNull.and(DEVICE_SHIFT.ENDS_AT.gt(now.atUtc()))
}

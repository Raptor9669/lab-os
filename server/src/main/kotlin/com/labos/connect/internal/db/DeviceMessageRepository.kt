package com.labos.connect.internal.db

import com.labos.connect.internal.db.jooq.Tables.DEVICE_MESSAGE
import com.labos.platform.DeviceId
import com.labos.platform.TenantContext
import com.labos.platform.atUtc
import org.jooq.DSLContext
import org.springframework.stereotype.Repository
import java.time.Instant
import java.util.UUID

/** A device message to send now: its ID, its type's code and its payload as JSON. */
internal data class DueMessage(
    val id: UUID,
    val type: String,
    val payload: String,
)

/** How a device message ended. */
internal enum class DeviceMessageStatus(
    val code: String,
) {
    WAITING("waiting"),
    DONE("done"),
    FAILED("failed"),
    SUPERSEDED("superseded"),
    EXPIRED("expired"),
}

/** The messages other modules queue for the current lab's devices (ADR-043); payloads are cleared once done with. */
@Repository
internal class DeviceMessageRepository(
    private val dsl: DSLContext,
) {
    /** Queues a message, superseding [device]'s waiting one with the same [key]. */
    @Suppress("LongParameterList")
    fun insert(
        id: UUID,
        device: DeviceId,
        type: String,
        payload: String,
        key: String?,
        createdAt: Instant,
        expiresAt: Instant,
    ) {
        if (key != null) {
            dsl
                .update(DEVICE_MESSAGE)
                .set(DEVICE_MESSAGE.STATUS, DeviceMessageStatus.SUPERSEDED.code)
                .set(DEVICE_MESSAGE.COMPLETED_AT, createdAt.atUtc())
                .setNull(DEVICE_MESSAGE.PAYLOAD)
                .where(
                    DEVICE_MESSAGE.DEVICE_ID.eq(device.value),
                    DEVICE_MESSAGE.KEY.eq(key),
                    DEVICE_MESSAGE.STATUS.eq(DeviceMessageStatus.WAITING.code),
                ).execute()
        }
        dsl
            .insertInto(DEVICE_MESSAGE)
            .set(DEVICE_MESSAGE.ID, id)
            .set(DEVICE_MESSAGE.TENANT_ID, TenantContext.current().value)
            .set(DEVICE_MESSAGE.DEVICE_ID, device.value)
            .set(DEVICE_MESSAGE.TYPE, type)
            .set(DEVICE_MESSAGE.PAYLOAD, payload)
            .set(DEVICE_MESSAGE.KEY, key)
            .set(DEVICE_MESSAGE.STATUS, DeviceMessageStatus.WAITING.code)
            .set(DEVICE_MESSAGE.CREATED_AT, createdAt.atUtc())
            .set(DEVICE_MESSAGE.EXPIRES_AT, expiresAt.atUtc())
            .execute()
    }

    /**
     * [device]'s messages to send now, oldest first: waiting and not expired, and either never
     * sent or sent before [resendBefore] without an acknowledgement. Those expired by [now] are
     * marked so first.
     */
    fun due(
        device: DeviceId,
        now: Instant,
        resendBefore: Instant,
        limit: Int,
    ): List<DueMessage> {
        dsl
            .update(DEVICE_MESSAGE)
            .set(DEVICE_MESSAGE.STATUS, DeviceMessageStatus.EXPIRED.code)
            .set(DEVICE_MESSAGE.COMPLETED_AT, now.atUtc())
            .set(DEVICE_MESSAGE.REASON, "The device didn't take it in time")
            .setNull(DEVICE_MESSAGE.PAYLOAD)
            .where(
                DEVICE_MESSAGE.DEVICE_ID.eq(device.value),
                DEVICE_MESSAGE.STATUS.eq(DeviceMessageStatus.WAITING.code),
                DEVICE_MESSAGE.EXPIRES_AT.le(now.atUtc()),
            ).execute()
        return dsl
            .select(DEVICE_MESSAGE.ID, DEVICE_MESSAGE.TYPE, DEVICE_MESSAGE.PAYLOAD)
            .from(DEVICE_MESSAGE)
            .where(
                DEVICE_MESSAGE.DEVICE_ID.eq(device.value),
                DEVICE_MESSAGE.STATUS.eq(DeviceMessageStatus.WAITING.code),
                DEVICE_MESSAGE.SENT_AT.isNull.or(DEVICE_MESSAGE.SENT_AT.le(resendBefore.atUtc())),
            ).orderBy(DEVICE_MESSAGE.CREATED_AT, DEVICE_MESSAGE.ID)
            .limit(limit)
            .fetch { (id, type, payload) -> DueMessage(id, type, payload) }
    }

    /** Records that [messages] were sent to their device [at]. */
    fun sent(
        messages: Collection<UUID>,
        at: Instant,
    ) {
        dsl
            .update(DEVICE_MESSAGE)
            .set(DEVICE_MESSAGE.ATTEMPTS, DEVICE_MESSAGE.ATTEMPTS.plus(1))
            .set(DEVICE_MESSAGE.SENT_AT, at.atUtc())
            .where(DEVICE_MESSAGE.ID.`in`(messages), DEVICE_MESSAGE.STATUS.eq(DeviceMessageStatus.WAITING.code))
            .execute()
    }

    /** Records how [device]'s message [id] went, if it is still waiting; a repeated acknowledgement changes nothing. */
    fun complete(
        id: UUID,
        device: DeviceId,
        done: Boolean,
        reason: String?,
        at: Instant,
    ): Boolean =
        dsl
            .update(DEVICE_MESSAGE)
            .set(DEVICE_MESSAGE.STATUS, if (done) DeviceMessageStatus.DONE.code else DeviceMessageStatus.FAILED.code)
            .set(DEVICE_MESSAGE.COMPLETED_AT, at.atUtc())
            .set(DEVICE_MESSAGE.REASON, reason.takeUnless { done })
            .setNull(DEVICE_MESSAGE.PAYLOAD)
            .where(
                DEVICE_MESSAGE.ID.eq(id),
                DEVICE_MESSAGE.DEVICE_ID.eq(device.value),
                DEVICE_MESSAGE.STATUS.eq(DeviceMessageStatus.WAITING.code),
            )
            .execute() == 1

    /** Expires [device]'s waiting messages, such as when it is revoked. */
    fun expireAll(
        device: DeviceId,
        reason: String,
        at: Instant,
    ): Int =
        dsl
            .update(DEVICE_MESSAGE)
            .set(DEVICE_MESSAGE.STATUS, DeviceMessageStatus.EXPIRED.code)
            .set(DEVICE_MESSAGE.COMPLETED_AT, at.atUtc())
            .set(DEVICE_MESSAGE.REASON, reason)
            .setNull(DEVICE_MESSAGE.PAYLOAD)
            .where(DEVICE_MESSAGE.DEVICE_ID.eq(device.value), DEVICE_MESSAGE.STATUS.eq(DeviceMessageStatus.WAITING.code))
            .execute()
}

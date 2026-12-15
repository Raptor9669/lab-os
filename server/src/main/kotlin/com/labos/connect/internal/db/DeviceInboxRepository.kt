package com.labos.connect.internal.db

import com.labos.connect.internal.db.jooq.Tables.DEVICE_INBOX
import com.labos.platform.DeviceId
import com.labos.platform.TenantContext
import com.labos.platform.atUtc
import org.jooq.DSLContext
import org.springframework.stereotype.Repository
import java.time.Instant
import java.util.UUID

/** The messages each device sent that the server has processed (guide §11.3). */
@Repository
internal class DeviceInboxRepository(
    private val dsl: DSLContext,
) {
    /** Records [message] from [device]; says whether it is new, so a message sent twice is processed once. */
    fun receive(
        device: DeviceId,
        message: UUID,
        at: Instant,
    ): Boolean =
        dsl
            .insertInto(DEVICE_INBOX)
            .set(DEVICE_INBOX.TENANT_ID, TenantContext.current().value)
            .set(DEVICE_INBOX.DEVICE_ID, device.value)
            .set(DEVICE_INBOX.MESSAGE_ID, message)
            .set(DEVICE_INBOX.RECEIVED_AT, at.atUtc())
            .onConflictDoNothing()
            .execute() == 1
}

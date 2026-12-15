package com.labos.connect.internal.app

import com.labos.connect.events.DeviceRevoked
import com.labos.connect.internal.ConnectPermissions
import com.labos.connect.internal.db.DeviceMessageRepository
import com.labos.connect.internal.db.DeviceRepository
import com.labos.connect.internal.db.PrintJobRepository
import com.labos.connect.internal.domain.Device
import com.labos.connect.internal.domain.DeviceStatus
import com.labos.connect.protocol.Channel
import com.labos.platform.ActorContext
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.DeviceId
import com.labos.platform.Ids
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import com.labos.platform.TenantContext
import com.labos.platform.nowMicros
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.support.TransactionSynchronization
import org.springframework.transaction.support.TransactionSynchronizationManager
import java.time.Clock

/**
 * Revokes a device (REQ-CONN-002, ADR-042): its certificates are refused from now on, the jobs
 * still waiting for it expire, and once the revocation commits, its channel on this server closes.
 * A channel open on another server closes at the device's next heartbeat. Revoking is never behind
 * an entitlement: a lab on any plan can cut off a device.
 */
@Service
internal class RevokeDevice(
    private val policy: Policy,
    private val devices: DeviceRepository,
    private val printJobs: PrintJobRepository,
    private val deviceMessages: DeviceMessageRepository,
    private val channels: DeviceChannels,
    private val auditLog: AuditLog,
    private val events: ApplicationEventPublisher,
    private val clock: Clock,
) {
    @Transactional
    fun revoke(id: DeviceId): Device {
        policy.require(ConnectPermissions.REVOKE_DEVICES, Purpose.CARE)
        val device =
            devices.lockAndFind(id)?.takeIf { policy.allows(ConnectPermissions.REVOKE_DEVICES, it.siteId) }
                ?: throw ResourceNotFound("device")
        if (device.status == DeviceStatus.REVOKED) return device
        val now = clock.nowMicros()
        val by = ActorContext.current().userId
        devices.revoke(device.id, now, by)
        val expired = printJobs.expireAll(device.id, "The device was revoked", now)
        deviceMessages.expireAll(device.id, "The device was revoked", now)
        auditLog.record(
            AuditEntry(
                "connect.device.revoked",
                EnrolDevice.ENTITY,
                device.id.value,
                Purpose.CARE,
                detail = mapOf("site" to device.siteId.value, "expiredJobs" to expired),
            ),
        )
        events.publishEvent(DeviceRevoked(Ids.new(), TenantContext.current(), now, device.id, device.siteId))
        TransactionSynchronizationManager.registerSynchronization(
            object : TransactionSynchronization {
                override fun afterCommit() = channels.disconnect(device.id, Channel.CLOSE_REVOKED, "The lab revoked this device")
            },
        )
        return device.copy(status = DeviceStatus.REVOKED, revokedAt = now, revokedBy = by)
    }
}

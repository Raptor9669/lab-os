package com.labos.connect.internal.app

import com.labos.connect.DeviceDetails
import com.labos.connect.DeviceMessages
import com.labos.connect.internal.db.DeviceMessageRepository
import com.labos.connect.internal.db.DeviceRepository
import com.labos.connect.internal.domain.DeviceStatus
import com.labos.connect.protocol.MessageType
import com.labos.connect.protocol.Payload
import com.labos.connect.protocol.ProtocolCodec
import com.labos.connect.protocol.Sender
import com.labos.platform.DeviceId
import com.labos.platform.Ids
import com.labos.platform.nowMicros
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.support.TransactionSynchronization
import org.springframework.transaction.support.TransactionSynchronizationManager
import java.time.Clock
import java.time.Instant

/**
 * Messages other modules queue for devices (ADR-043, ADR-049), written in the caller's transaction
 * and sent once it commits, like print jobs. A device is queued only the types its kind takes.
 */
@Service
internal class DeviceOutbox(
    private val devices: DeviceRepository,
    private val messages: DeviceMessageRepository,
    private val channels: DeviceChannels,
    private val clock: Clock,
) : DeviceMessages {
    private val codec = ProtocolCodec()

    @Transactional(readOnly = true)
    override fun device(device: DeviceId): DeviceDetails? =
        devices.find(device)?.let { DeviceDetails(it.id, it.name, it.siteId, it.status == DeviceStatus.ACTIVE) }

    @Transactional(propagation = Propagation.MANDATORY)
    override fun queue(
        device: DeviceId,
        payload: Payload,
        expiresAt: Instant,
        key: String?,
    ) {
        val type = MessageType.of(payload)
        require(type.sender == Sender.CLOUD) { "A device is sent only what the cloud sends: not ${type.code}" }
        val target = devices.channelDevice(device) ?: return
        require(target.kind in type.devices) { "A ${target.kind.code} isn't sent ${type.code}" }
        if (target.status != DeviceStatus.ACTIVE) return
        messages.insert(Ids.new(), device, type.code, codec.write(payload), key, clock.nowMicros(), expiresAt)
        TransactionSynchronizationManager.registerSynchronization(
            object : TransactionSynchronization {
                override fun afterCommit() = channels.wake(device)
            },
        )
    }
}

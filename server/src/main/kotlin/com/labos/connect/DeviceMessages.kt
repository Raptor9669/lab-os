package com.labos.connect

import com.labos.connect.protocol.AnalyzerMessage
import com.labos.connect.protocol.Payload
import com.labos.platform.DeviceId
import com.labos.platform.SiteId
import java.time.Instant
import java.util.UUID

/** A Lab Connect device, as the modules that send it messages see it. */
data class DeviceDetails(
    val id: DeviceId,
    val name: String,
    val siteId: SiteId,
    /** False once the device is revoked: it takes no messages. */
    val active: Boolean,
)

/**
 * Messages to Lab Connect devices, for the modules that configure what a device does, such as
 * instruments' analyzers and order cache (ADR-043). It checks no permission of its own: the use
 * case calling it has checked its own.
 */
interface DeviceMessages {
    /** [device], or null when the lab has no such device. */
    fun device(device: DeviceId): DeviceDetails?

    /**
     * Queues [payload] for [device], in the caller's transaction, which must exist: it goes to the
     * device once that transaction commits, again until the device acknowledges it, and no longer
     * after [expiresAt]. A message with a [key] supersedes the device's waiting one with the same
     * key, so only the latest goes. Nothing is queued for a revoked device.
     */
    fun queue(
        device: DeviceId,
        payload: Payload,
        expiresAt: Instant,
        key: String? = null,
    )
}

/** Refuses a message a device sent: the device is told [reason], and keeps the message aside. */
class DeviceMessageRefused(
    reason: String,
    cause: Throwable? = null,
) : RuntimeException(reason, cause)

/**
 * Takes the analyzer messages Lab Connect devices send (ADR-043). The instruments module
 * implements it; `connect` calls it once for each message, inside the device's tenant, as the
 * device, in the transaction that records the message in the device's inbox.
 */
interface AnalyzerMessageReceiver {
    /**
     * Stores [message], which [device] sent with the ID [messageId]. Throws [DeviceMessageRefused]
     * for a message the device may not send, such as one from an analyzer that isn't the device's.
     */
    fun received(
        device: DeviceId,
        messageId: UUID,
        message: AnalyzerMessage,
    )
}

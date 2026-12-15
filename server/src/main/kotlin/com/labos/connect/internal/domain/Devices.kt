package com.labos.connect.internal.domain

import com.labos.connect.PrintJobId
import com.labos.connect.PrinterId
import com.labos.connect.PrinterLanguage
import com.labos.platform.DeviceId
import com.labos.platform.SiteId
import com.labos.platform.UserId
import java.time.Duration
import java.time.Instant

enum class DeviceStatus(
    val code: String,
) {
    ACTIVE("active"),
    REVOKED("revoked"),
    ;

    companion object {
        fun fromCode(code: String): DeviceStatus = entries.first { it.code == code }
    }
}

/** Whether a device is there now, as the staff web shows it (ADR-042). */
enum class Presence {
    ONLINE,
    OFFLINE,
    REVOKED,
}

/** A Lab Connect agent on a PC at one of the lab's sites (guide §22.6). */
data class Device(
    val id: DeviceId,
    val siteId: SiteId,
    val name: String,
    val status: DeviceStatus,
    val enrolledAt: Instant,
    /** The lab admin who made the code it enrolled with. */
    val enrolledBy: UserId,
    val revokedAt: Instant? = null,
    val revokedBy: UserId? = null,
    val agentVersion: String? = null,
    val protocolVersion: Int? = null,
    /** The server's clock less the device's, when the agent last said hello. */
    val clockOffset: Duration? = null,
    val lastSeenAt: Instant? = null,
) {
    /** Online while its heartbeats keep coming, offline once none has for [offlineAfter]. */
    fun presence(
        now: Instant,
        offlineAfter: Duration,
    ): Presence =
        when {
            status == DeviceStatus.REVOKED -> Presence.REVOKED
            lastSeenAt != null && lastSeenAt > now - offlineAfter -> Presence.ONLINE
            else -> Presence.OFFLINE
        }

    /** The device's clock offset, when it is more than [tolerance] either way. */
    fun clockOffsetBeyond(tolerance: Duration): Duration? = clockOffset?.takeIf { it.abs() > tolerance }
}

enum class PrinterStatus(
    val code: String,
) {
    ACTIVE("active"),
    REMOVED("removed"),
    ;

    companion object {
        fun fromCode(code: String): PrinterStatus = entries.first { it.code == code }
    }
}

/** A printer a device reaches on the lab's network, which takes raw printer commands (guide §11.7). */
data class Printer(
    val id: PrinterId,
    val deviceId: DeviceId,
    val name: String,
    val language: PrinterLanguage,
    val host: String,
    val port: Int,
    val status: PrinterStatus,
)

/** How a print job went (ADR-042): waiting until its device acknowledges it. */
enum class PrintJobStatus(
    val code: String,
) {
    WAITING("waiting"),
    PRINTED("printed"),
    FAILED("failed"),
    EXPIRED("expired"),
    ;

    companion object {
        fun fromCode(code: String): PrintJobStatus = entries.first { it.code == code }
    }
}

/** A print job as staff see it: where it went and how it went. */
data class PrintJob(
    val id: PrintJobId,
    val deviceId: DeviceId,
    val printerId: PrinterId,
    val printerName: String,
    val status: PrintJobStatus,
    val createdAt: Instant,
    val completedAt: Instant? = null,
    val reason: String? = null,
)

/** A job its device has still to take, with where it goes and what it prints. */
class DueJob(
    val id: PrintJobId,
    val host: String,
    val port: Int,
    val commands: ByteArray,
)

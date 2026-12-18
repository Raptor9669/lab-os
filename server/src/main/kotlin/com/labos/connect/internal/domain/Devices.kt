package com.labos.connect.internal.domain

import com.labos.connect.PrintJobId
import com.labos.connect.PrinterId
import com.labos.connect.PrinterKind
import com.labos.connect.PrinterLanguage
import com.labos.connect.protocol.DeviceKind
import com.labos.connect.protocol.PairingStatus
import com.labos.platform.DeviceId
import com.labos.platform.SiteId
import com.labos.platform.UserId
import java.time.Duration
import java.time.Instant
import java.util.UUID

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
    ;

    companion object {
        /** Online while heartbeats keep coming, offline once none has come for [offlineAfter] before [now]. */
        fun of(
            status: DeviceStatus,
            lastSeenAt: Instant?,
            now: Instant,
            offlineAfter: Duration,
        ): Presence =
            when {
                status == DeviceStatus.REVOKED -> REVOKED
                lastSeenAt != null && lastSeenAt > now - offlineAfter -> ONLINE
                else -> OFFLINE
            }
    }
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
    ): Presence = Presence.of(status, lastSeenAt, now, offlineAfter)

    /** The device's clock offset, when it is more than [tolerance] either way. */
    fun clockOffsetBeyond(tolerance: Duration): Duration? = clockOffset?.takeIf { it.abs() > tolerance }
}

/**
 * A signing helper (guide §11.1, ADR-049): the program on a PC that signs with a signatory's DSC
 * token, paired with that signatory alone. It belongs to no site: the signatory takes it, and their
 * token, wherever they sign.
 */
data class SigningHelper(
    val id: DeviceId,
    /** The signatory it signs for, who paired it. */
    val userId: UserId,
    /** What the signatory called the PC it is on. */
    val name: String,
    val status: DeviceStatus,
    val pairedAt: Instant,
    val revokedAt: Instant? = null,
    val revokedBy: UserId? = null,
    val helperVersion: String? = null,
    val lastSeenAt: Instant? = null,
    /** Where its channel came from at its last hello. */
    val address: String? = null,
) {
    fun presence(
        now: Instant,
        offlineAfter: Duration,
    ): Presence = Presence.of(status, lastSeenAt, now, offlineAfter)
}

/** Any device, as the channel sees it when it connects: of either kind. */
data class ChannelDevice(
    val id: DeviceId,
    val kind: DeviceKind,
    val status: DeviceStatus,
    /** An agent's site; null for a signing helper. */
    val siteId: SiteId?,
    /** A signing helper's signatory; null for an agent. */
    val userId: UserId?,
)

/**
 * A signing helper's request to pair (ADR-049), as the database keeps it: by the hash of the code
 * it shows, with the certificate request it sent and, once a signatory has entered the code, the
 * helper's device and certificate.
 */
data class Pairing(
    val id: UUID,
    val csr: String,
    val createdAt: Instant,
    val expiresAt: Instant,
    val pairedAt: Instant? = null,
    val pairedBy: UserId? = null,
    val deviceId: DeviceId? = null,
    /** The helper's certificate, then the device CA's, in PEM. */
    val certificate: String? = null,
) {
    fun status(now: Instant): PairingStatus =
        when {
            pairedAt != null -> PairingStatus.PAIRED
            now < expiresAt -> PairingStatus.WAITING
            else -> PairingStatus.EXPIRED
        }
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

/** How a device reaches a printer (guide §11.7, ADR-082). */
sealed interface PrinterConnection {
    val kind: PrinterKind

    /** A label printer on the lab's network that takes raw [language] commands at [host]:[port]. */
    data class Network(
        val language: PrinterLanguage,
        val host: String,
        val port: Int,
    ) : PrinterConnection {
        override val kind: PrinterKind get() = PrinterKind.LABEL
    }

    /** A report printer: the print queue [name] on the device's PC, taking paper from [tray] when one is named. */
    data class Queue(
        val name: String,
        val tray: String?,
    ) : PrinterConnection {
        override val kind: PrinterKind get() = PrinterKind.REPORT
    }
}

/** A printer a device reaches. */
data class Printer(
    val id: PrinterId,
    val deviceId: DeviceId,
    val name: String,
    val connection: PrinterConnection,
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

/** A job its device has still to take, with where it goes and what it prints: printer commands, or a PDF. */
class DueJob(
    val id: PrintJobId,
    val connection: PrinterConnection,
    val data: ByteArray,
    val copies: Int,
)

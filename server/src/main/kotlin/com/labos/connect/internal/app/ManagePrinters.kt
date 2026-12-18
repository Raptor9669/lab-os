package com.labos.connect.internal.app

import com.labos.connect.PrinterId
import com.labos.connect.PrinterKind
import com.labos.connect.PrinterLanguage
import com.labos.connect.internal.ConnectFeatures
import com.labos.connect.internal.ConnectPermissions
import com.labos.connect.internal.ConnectProperties
import com.labos.connect.internal.db.DeviceRepository
import com.labos.connect.internal.db.PrinterRepository
import com.labos.connect.internal.domain.Device
import com.labos.connect.internal.domain.DeviceRevoked
import com.labos.connect.internal.domain.DeviceStatus
import com.labos.connect.internal.domain.Presence
import com.labos.connect.internal.domain.Printer
import com.labos.connect.internal.domain.PrinterConnection
import com.labos.connect.internal.domain.PrinterNameTaken
import com.labos.connect.internal.domain.PrinterStatus
import com.labos.connect.protocol.PrintDocument
import com.labos.platform.ActorContext
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.DeviceId
import com.labos.platform.Entitlements
import com.labos.platform.FieldError
import com.labos.platform.Ids
import com.labos.platform.InvalidInput
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import com.labos.platform.nowMicros
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/**
 * A printer to add to a device: a label printer with its [language], [host] and [port], or a report
 * printer with its print [queue] and optionally its [tray] (ADR-082). The other kind's fields are
 * refused.
 */
data class NewPrinter(
    val name: String,
    val kind: PrinterKind,
    val language: PrinterLanguage? = null,
    val host: String? = null,
    val port: Int? = null,
    val queue: String? = null,
    val tray: String? = null,
)

/** Adds and removes the printers each device reaches (ADR-042, ADR-082); the lab admin's. */
@Service
internal class ManagePrinters(
    private val entitlements: Entitlements,
    private val policy: Policy,
    private val devices: DeviceRepository,
    private val printers: PrinterRepository,
    private val properties: ConnectProperties,
    private val auditLog: AuditLog,
    private val clock: Clock,
) {
    @Transactional
    fun add(
        deviceId: DeviceId,
        new: NewPrinter,
    ): PrinterState {
        entitlements.require(ConnectFeatures.DEVICES)
        policy.require(ConnectPermissions.MANAGE_PRINTERS, Purpose.CARE)
        val connection = connectionOf(new)
        // Under the device's lock, so two printers of one name can't both pass.
        val device =
            devices.lockAndFind(deviceId)?.takeIf { policy.allows(ConnectPermissions.MANAGE_PRINTERS, it.siteId) }
                ?: throw ResourceNotFound("device")
        if (device.status == DeviceStatus.REVOKED) throw DeviceRevoked()
        val name = new.name.trim()
        if (printers.nameTaken(device.id, name)) throw PrinterNameTaken()
        val printer = Printer(PrinterId(Ids.new()), device.id, name, connection, PrinterStatus.ACTIVE)
        printers.insert(printer, clock.nowMicros(), checkNotNull(ActorContext.current().userId) { "Staff add printers" })
        recorded("connect.printer.added", printer)
        return PrinterState(printer, online(device))
    }

    @Transactional
    fun remove(id: PrinterId): PrinterState {
        policy.require(ConnectPermissions.MANAGE_PRINTERS, Purpose.CARE)
        val printer = printers.lockAndFind(id) ?: throw ResourceNotFound("printer")
        val device =
            devices.find(printer.deviceId)?.takeIf { policy.allows(ConnectPermissions.MANAGE_PRINTERS, it.siteId) }
                ?: throw ResourceNotFound("printer")
        if (printer.status == PrinterStatus.REMOVED) return PrinterState(printer, online(device))
        printers.remove(printer.id, clock.nowMicros(), ActorContext.current().userId)
        val removed = printer.copy(status = PrinterStatus.REMOVED)
        recorded("connect.printer.removed", removed)
        return PrinterState(removed, online(device))
    }

    /** How [new] is reached, or [InvalidInput] naming each field that is missing, malformed or the other kind's. */
    private fun connectionOf(new: NewPrinter): PrinterConnection {
        val host = new.host?.trim()
        val queue = new.queue?.trim()
        val tray = new.tray?.trim()?.takeIf { it.isNotEmpty() }
        val errors =
            when (new.kind) {
                PrinterKind.LABEL -> {
                    listOfNotNull(
                        FieldError("language", "Required").takeIf { new.language == null },
                        FieldError("host", if (host == null) "Required" else "Format").takeIf { host == null || !HOST.matches(host) },
                        FieldError("port", "Required").takeIf { new.port == null },
                        FieldError("queue", "Unsupported").takeIf { new.queue != null },
                        FieldError("tray", "Unsupported").takeIf { new.tray != null },
                    )
                }

                PrinterKind.REPORT -> {
                    listOfNotNull(
                        FieldError("queue", if (queue == null) "Required" else "Format").takeIf { queue == null || !NAME.matches(queue) },
                        FieldError("tray", "Format").takeIf { tray != null && !NAME.matches(tray) },
                        FieldError("language", "Unsupported").takeIf { new.language != null },
                        FieldError("host", "Unsupported").takeIf { new.host != null },
                        FieldError("port", "Unsupported").takeIf { new.port != null },
                    )
                }
            }
        if (errors.isNotEmpty()) throw InvalidInput("CONNECT_PRINTER_INVALID", "The printer's details are invalid", errors)
        return when (new.kind) {
            PrinterKind.LABEL -> PrinterConnection.Network(checkNotNull(new.language), checkNotNull(host), checkNotNull(new.port))
            PrinterKind.REPORT -> PrinterConnection.Queue(checkNotNull(queue), tray)
        }
    }

    private fun online(device: Device): Boolean = device.presence(clock.instant(), properties.channel.offlineAfter) == Presence.ONLINE

    private fun recorded(
        action: String,
        printer: Printer,
    ) {
        auditLog.record(
            AuditEntry(
                action,
                ENTITY,
                printer.id.value,
                Purpose.CARE,
                detail =
                    mapOf(
                        "device" to printer.deviceId.value,
                        "kind" to printer.connection.kind.code,
                        "language" to (printer.connection as? PrinterConnection.Network)?.language?.code,
                    ),
            ),
        )
    }

    private companion object {
        const val ENTITY = "connect.printer"

        /** A host name or an IPv4 address on the lab's network. */
        val HOST = Regex("^(?=.{1,253}$)[A-Za-z0-9]([A-Za-z0-9-]{0,61}[A-Za-z0-9])?(\\.[A-Za-z0-9]([A-Za-z0-9-]{0,61}[A-Za-z0-9])?)*$")

        /** A print queue's or a tray's name, as the PC shows it: printable, on one line. */
        val NAME = Regex("^[^\\p{Cntrl}]{1,${PrintDocument.MAX_NAME_LENGTH}}$")
    }
}

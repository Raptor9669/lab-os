package com.labos.connect.internal.app

import com.labos.connect.PrinterId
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
import com.labos.connect.internal.domain.PrinterNameTaken
import com.labos.connect.internal.domain.PrinterStatus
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

/** A printer to add to a device. */
data class NewPrinter(
    val name: String,
    val language: PrinterLanguage,
    val host: String,
    val port: Int,
)

/** Adds and removes the printers each device reaches (ADR-042); the lab admin's. */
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
        val host = new.host.trim()
        if (!HOST.matches(
                host,
            )
        ) {
            throw InvalidInput("CONNECT_PRINTER_INVALID", "The printer's address is invalid", listOf(FieldError("host", "Format")))
        }
        // Under the device's lock, so two printers of one name can't both pass.
        val device =
            devices.lockAndFind(deviceId)?.takeIf { policy.allows(ConnectPermissions.MANAGE_PRINTERS, it.siteId) }
                ?: throw ResourceNotFound("device")
        if (device.status == DeviceStatus.REVOKED) throw DeviceRevoked()
        val name = new.name.trim()
        if (printers.nameTaken(device.id, name)) throw PrinterNameTaken()
        val printer = Printer(PrinterId(Ids.new()), device.id, name, new.language, host, new.port, PrinterStatus.ACTIVE)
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
                detail = mapOf("device" to printer.deviceId.value, "language" to printer.language.code),
            ),
        )
    }

    private companion object {
        const val ENTITY = "connect.printer"

        /** A host name or an IPv4 address on the lab's network. */
        val HOST = Regex("^(?=.{1,253}$)[A-Za-z0-9]([A-Za-z0-9-]{0,61}[A-Za-z0-9])?(\\.[A-Za-z0-9]([A-Za-z0-9-]{0,61}[A-Za-z0-9])?)*$")
    }
}

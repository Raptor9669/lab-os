package com.labos.connect.internal.web

import com.labos.connect.internal.app.DeviceDetails
import com.labos.connect.internal.app.IssuedEnrolmentCode
import com.labos.connect.internal.app.PrinterState
import com.labos.connect.internal.domain.Presence
import com.labos.connect.internal.domain.PrinterConnection
import com.labos.connect.internal.web.api.model.Device
import com.labos.connect.internal.web.api.model.DeviceStatus
import com.labos.connect.internal.web.api.model.EnrolmentCode
import com.labos.connect.internal.web.api.model.PrintJob
import com.labos.connect.internal.web.api.model.PrintJobPrinter
import com.labos.connect.internal.web.api.model.PrintJobStatus
import com.labos.connect.internal.web.api.model.Printer
import com.labos.connect.internal.web.api.model.PrinterLanguage
import com.labos.connect.internal.web.api.model.PrinterStatus
import com.labos.connect.internal.web.api.model.Site
import com.labos.platform.SiteDetails
import com.labos.platform.atUtc
import org.springframework.core.convert.converter.Converter
import org.springframework.stereotype.Component
import com.labos.connect.internal.domain.PrintJob as PrintJobRecord
import com.labos.connect.internal.web.api.model.PrinterKind as PrinterKindView

internal fun DeviceDetails.toView(): Device =
    Device(
        id = device.id.value,
        name = device.name,
        site = site.toView(),
        status =
            when (presence) {
                Presence.ONLINE -> DeviceStatus.ONLINE
                Presence.OFFLINE -> DeviceStatus.OFFLINE
                Presence.REVOKED -> DeviceStatus.REVOKED
            },
        enrolledAt = device.enrolledAt.atUtc(),
        printers = printers.map { it.toView() },
        agentVersion = device.agentVersion,
        lastSeenAt = device.lastSeenAt?.atUtc(),
        clockOffsetSeconds = clockOffset?.toSeconds()?.toInt(),
        certificateExpiresAt = certificateExpiresAt?.atUtc(),
        revokedAt = device.revokedAt?.atUtc(),
        offlineAlertedAt = offlineAlertedAt?.atUtc(),
    )

internal fun PrinterState.toView(): Printer =
    Printer(
        id = printer.id.value,
        deviceId = printer.deviceId.value,
        name = printer.name,
        kind = PrinterKindView.valueOf(printer.connection.kind.name),
        language = (printer.connection as? PrinterConnection.Network)?.let { PrinterLanguage.valueOf(it.language.name) },
        host = (printer.connection as? PrinterConnection.Network)?.host,
        port = (printer.connection as? PrinterConnection.Network)?.port,
        queue = (printer.connection as? PrinterConnection.Queue)?.name,
        tray = (printer.connection as? PrinterConnection.Queue)?.tray,
        status = PrinterStatus.valueOf(printer.status.name),
        online = online,
    )

/** The code itself only when [shown]: in the response that made it, never in a stored one. */
internal fun IssuedEnrolmentCode.toView(shown: Boolean): EnrolmentCode =
    EnrolmentCode(
        id = id,
        lab = lab,
        deviceName = deviceName,
        site = site.toView(),
        expiresAt = expiresAt.atUtc(),
        code = code.display.takeIf { shown },
    )

internal fun PrintJobRecord.toView(): PrintJob =
    PrintJob(
        id = id.value,
        printer = PrintJobPrinter(printerId.value, printerName),
        status = PrintJobStatus.valueOf(status.name),
        createdAt = createdAt.atUtc(),
        reason = reason,
        completedAt = completedAt?.atUtc(),
    )

internal fun SiteDetails.toView(): Site = Site(id.value, code, name)

/** Reads the printer listing's kind filter as the contract writes it. */
@Component
internal class PrinterKindConverter : Converter<String, PrinterKindView> {
    override fun convert(source: String): PrinterKindView = PrinterKindView.forValue(source)
}

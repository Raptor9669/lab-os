package com.labos.connect.internal.web

import com.labos.connect.PrintJobId
import com.labos.connect.PrinterId
import com.labos.connect.PrinterKind
import com.labos.connect.PrinterLanguage
import com.labos.connect.internal.ConnectPermissions
import com.labos.connect.internal.app.FindDevices
import com.labos.connect.internal.app.ManagePrinters
import com.labos.connect.internal.web.api.PrintersApi
import com.labos.connect.internal.web.api.model.NewPrinter
import com.labos.connect.internal.web.api.model.PrintJob
import com.labos.connect.internal.web.api.model.Printer
import com.labos.connect.internal.web.api.model.PrinterList
import com.labos.platform.DeviceId
import com.labos.platform.Idempotency
import com.labos.platform.IdempotentResponse
import com.labos.platform.Requires
import com.labos.platform.SiteId
import com.labos.platform.execute
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.RestController
import java.util.UUID
import com.labos.connect.internal.app.NewPrinter as PrinterToAdd
import com.labos.connect.internal.web.api.model.PrinterKind as PrinterKindView

/** The printers each device reaches, and their print jobs (contract: contracts/openapi/connect/connect.yaml, ADR-042). */
@RestController
internal class PrinterController(
    private val managePrinters: ManagePrinters,
    private val findDevices: FindDevices,
    private val idempotency: Idempotency,
) : PrintersApi {
    @Requires(ConnectPermissions.MANAGE_PRINTERS)
    override fun addPrinter(
        deviceId: UUID,
        idempotencyKey: UUID,
        newPrinter: NewPrinter,
    ): ResponseEntity<Printer> =
        idempotency
            .execute(idempotencyKey, ADD_PRINTER, mapOf("deviceId" to deviceId, "printer" to newPrinter)) {
                val added =
                    managePrinters.add(
                        DeviceId(deviceId),
                        PrinterToAdd(
                            name = newPrinter.name,
                            kind = PrinterKind.fromCode((newPrinter.kind ?: PrinterKindView.LABEL).value),
                            language = newPrinter.language?.let { PrinterLanguage.fromCode(it.value) },
                            host = newPrinter.host,
                            port = newPrinter.port,
                            queue = newPrinter.queue,
                            tray = newPrinter.tray,
                        ),
                    )
                IdempotentResponse.created(added.toView())
            }.toResponseEntity()

    @Requires(ConnectPermissions.VIEW_PRINTERS)
    override fun listPrinters(
        siteId: UUID,
        kind: PrinterKindView?,
    ): ResponseEntity<PrinterList> =
        ResponseEntity.ok(
            PrinterList(
                findDevices.printersAt(
                    SiteId(siteId),
                    kind?.let {
                        PrinterKind.fromCode(it.value)
                    },
                ).map { it.toView() },
            ),
        )

    @Requires(ConnectPermissions.MANAGE_PRINTERS)
    override fun removePrinter(
        printerId: UUID,
    ): ResponseEntity<Printer> = ResponseEntity.ok(managePrinters.remove(PrinterId(printerId)).toView())

    @Requires(ConnectPermissions.VIEW_PRINTERS)
    override fun getPrintJob(
        printJobId: UUID,
    ): ResponseEntity<PrintJob> = ResponseEntity.ok(findDevices.printJob(PrintJobId(printJobId)).toView())

    private companion object {
        const val ADD_PRINTER = "connect.printers.add"
    }
}

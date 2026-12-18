package com.labos.connect.internal.db

import com.labos.connect.PrinterId
import com.labos.connect.PrinterKind
import com.labos.connect.PrinterLanguage
import com.labos.connect.internal.db.jooq.Tables.DEVICE
import com.labos.connect.internal.db.jooq.Tables.PRINTER
import com.labos.connect.internal.db.jooq.tables.records.PrinterRecord
import com.labos.connect.internal.domain.DeviceStatus
import com.labos.connect.internal.domain.Printer
import com.labos.connect.internal.domain.PrinterConnection
import com.labos.connect.internal.domain.PrinterStatus
import com.labos.platform.DeviceId
import com.labos.platform.SiteId
import com.labos.platform.TenantContext
import com.labos.platform.UserId
import com.labos.platform.atUtc
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import java.time.Instant

/** The printers the current lab's devices reach. */
@Repository
internal class PrinterRepository(
    private val dsl: DSLContext,
) {
    fun insert(
        printer: Printer,
        at: Instant,
        by: UserId,
    ) {
        dsl
            .insertInto(PRINTER)
            .set(PRINTER.ID, printer.id.value)
            .set(PRINTER.TENANT_ID, TenantContext.current().value)
            .set(PRINTER.DEVICE_ID, printer.deviceId.value)
            .set(PRINTER.NAME, printer.name)
            .set(PRINTER.KIND, printer.connection.kind.code)
            .set(PRINTER.LANGUAGE, (printer.connection as? PrinterConnection.Network)?.language?.code)
            .set(PRINTER.HOST, (printer.connection as? PrinterConnection.Network)?.host)
            .set(PRINTER.PORT, (printer.connection as? PrinterConnection.Network)?.port)
            .set(PRINTER.QUEUE, (printer.connection as? PrinterConnection.Queue)?.name)
            .set(PRINTER.TRAY, (printer.connection as? PrinterConnection.Queue)?.tray)
            .set(PRINTER.STATUS, printer.status.code)
            .set(PRINTER.CREATED_AT, at.atUtc())
            .set(PRINTER.CREATED_BY, by.value)
            .execute()
    }

    fun find(id: PrinterId): Printer? = dsl.selectFrom(PRINTER).where(PRINTER.ID.eq(id.value)).fetchOne()?.let(::toPrinter)

    /** [id], held still until the transaction ends. */
    fun lockAndFind(
        id: PrinterId,
    ): Printer? = dsl.selectFrom(PRINTER).where(PRINTER.ID.eq(id.value)).forUpdate().fetchOne()?.let(::toPrinter)

    /** Whether another of [device]'s printers, not removed, has [name], whatever its case. */
    fun nameTaken(
        device: DeviceId,
        name: String,
    ): Boolean =
        dsl.fetchExists(
            PRINTER,
            PRINTER.DEVICE_ID.eq(device.value),
            PRINTER.STATUS.eq(PrinterStatus.ACTIVE.code),
            DSL.lower(PRINTER.NAME).eq(name.lowercase()),
        )

    /** [devices]' printers that aren't removed, by name. */
    fun activeOf(devices: Collection<DeviceId>): List<Printer> =
        dsl
            .selectFrom(PRINTER)
            .where(PRINTER.DEVICE_ID.`in`(devices.map { it.value }), PRINTER.STATUS.eq(PrinterStatus.ACTIVE.code))
            .orderBy(DSL.lower(PRINTER.NAME), PRINTER.ID)
            .fetch()
            .map(::toPrinter)

    /** The printers at [site] that take jobs, of [kind] when given: not removed, and their devices not revoked. */
    fun takingJobsAt(
        site: SiteId,
        kind: PrinterKind?,
    ): List<Printer> =
        dsl
            .select(PRINTER.asterisk())
            .from(PRINTER)
            .join(DEVICE)
            .on(DEVICE.TENANT_ID.eq(PRINTER.TENANT_ID), DEVICE.ID.eq(PRINTER.DEVICE_ID))
            .where(
                DEVICE.SITE_ID.eq(site.value),
                DEVICE.STATUS.eq(DeviceStatus.ACTIVE.code),
                PRINTER.STATUS.eq(PrinterStatus.ACTIVE.code),
                kind?.let { PRINTER.KIND.eq(it.code) } ?: DSL.noCondition(),
            )
            .orderBy(DSL.lower(PRINTER.NAME), PRINTER.ID)
            .fetchInto(PRINTER)
            .map(::toPrinter)

    fun remove(
        id: PrinterId,
        at: Instant,
        by: UserId?,
    ) {
        dsl
            .update(PRINTER)
            .set(PRINTER.STATUS, PrinterStatus.REMOVED.code)
            .set(PRINTER.REMOVED_AT, at.atUtc())
            .set(PRINTER.REMOVED_BY, by?.value)
            .where(PRINTER.ID.eq(id.value))
            .execute()
    }

    private fun toPrinter(record: PrinterRecord): Printer =
        Printer(
            id = PrinterId(record.id),
            deviceId = DeviceId(record.deviceId),
            name = record.name,
            connection = connectionOf(record),
            status = PrinterStatus.fromCode(record.status),
        )

    companion object {
        /** How a printer stored as [record] is reached. */
        fun connectionOf(record: PrinterRecord): PrinterConnection =
            when (PrinterKind.fromCode(record.kind)) {
                PrinterKind.LABEL -> {
                    PrinterConnection.Network(
                        PrinterLanguage.fromCode(checkNotNull(record.language)),
                        checkNotNull(record.host),
                        checkNotNull(record.port),
                    )
                }

                PrinterKind.REPORT -> {
                    PrinterConnection.Queue(checkNotNull(record.queue), record.tray)
                }
            }
    }
}

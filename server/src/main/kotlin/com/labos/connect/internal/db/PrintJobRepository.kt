package com.labos.connect.internal.db

import com.labos.connect.PrintJobId
import com.labos.connect.PrinterId
import com.labos.connect.internal.db.jooq.Tables.PRINTER
import com.labos.connect.internal.db.jooq.Tables.PRINT_JOB
import com.labos.connect.internal.domain.DueJob
import com.labos.connect.internal.domain.PrintJob
import com.labos.connect.internal.domain.PrintJobStatus
import com.labos.platform.DeviceId
import com.labos.platform.TenantContext
import com.labos.platform.UserId
import com.labos.platform.atUtc
import org.jooq.DSLContext
import org.springframework.stereotype.Repository
import java.time.Instant

/**
 * The current lab's print jobs (ADR-042, ADR-082). What a job prints, a label's commands or a
 * report's PDF, names patients, so it is cleared once the job is done with.
 */
@Repository
internal class PrintJobRepository(
    private val dsl: DSLContext,
) {
    @Suppress("LongParameterList")
    fun insert(
        id: PrintJobId,
        device: DeviceId,
        printer: PrinterId,
        data: ByteArray,
        copies: Int,
        createdAt: Instant,
        createdBy: UserId?,
        expiresAt: Instant,
    ) {
        dsl
            .insertInto(PRINT_JOB)
            .set(PRINT_JOB.ID, id.value)
            .set(PRINT_JOB.TENANT_ID, TenantContext.current().value)
            .set(PRINT_JOB.DEVICE_ID, device.value)
            .set(PRINT_JOB.PRINTER_ID, printer.value)
            .set(PRINT_JOB.DATA, data)
            .set(PRINT_JOB.COPIES, copies)
            .set(PRINT_JOB.STATUS, PrintJobStatus.WAITING.code)
            .set(PRINT_JOB.CREATED_AT, createdAt.atUtc())
            .set(PRINT_JOB.CREATED_BY, createdBy?.value)
            .set(PRINT_JOB.EXPIRES_AT, expiresAt.atUtc())
            .execute()
    }

    fun find(id: PrintJobId): PrintJob? =
        dsl
            .select(PRINT_JOB.asterisk(), PRINTER.NAME)
            .from(PRINT_JOB)
            .join(PRINTER)
            .on(PRINTER.TENANT_ID.eq(PRINT_JOB.TENANT_ID), PRINTER.ID.eq(PRINT_JOB.PRINTER_ID))
            .where(PRINT_JOB.ID.eq(id.value))
            .fetchOne { record ->
                PrintJob(
                    id = PrintJobId(record.get(PRINT_JOB.ID)),
                    deviceId = DeviceId(record.get(PRINT_JOB.DEVICE_ID)),
                    printerId = PrinterId(record.get(PRINT_JOB.PRINTER_ID)),
                    printerName = record.get(PRINTER.NAME),
                    status = PrintJobStatus.fromCode(record.get(PRINT_JOB.STATUS)),
                    createdAt = record.get(PRINT_JOB.CREATED_AT).toInstant(),
                    completedAt = record.get(PRINT_JOB.COMPLETED_AT)?.toInstant(),
                    reason = record.get(PRINT_JOB.REASON),
                )
            }

    /**
     * [device]'s jobs to send now, oldest first: waiting and not expired, and either never sent or
     * sent before [resendBefore] without an acknowledgement.
     */
    fun due(
        device: DeviceId,
        now: Instant,
        resendBefore: Instant,
        limit: Int,
    ): List<DueJob> =
        dsl
            .select(PRINT_JOB.ID, PRINT_JOB.DATA, PRINT_JOB.COPIES, PRINTER.asterisk())
            .from(PRINT_JOB)
            .join(PRINTER)
            .on(PRINTER.TENANT_ID.eq(PRINT_JOB.TENANT_ID), PRINTER.ID.eq(PRINT_JOB.PRINTER_ID))
            .where(
                PRINT_JOB.DEVICE_ID.eq(device.value),
                PRINT_JOB.STATUS.eq(PrintJobStatus.WAITING.code),
                PRINT_JOB.EXPIRES_AT.gt(now.atUtc()),
                PRINT_JOB.SENT_AT.isNull.or(PRINT_JOB.SENT_AT.le(resendBefore.atUtc())),
            ).orderBy(PRINT_JOB.CREATED_AT, PRINT_JOB.ID)
            .limit(limit)
            .fetch { record ->
                DueJob(
                    PrintJobId(record.get(PRINT_JOB.ID)),
                    PrinterRepository.connectionOf(record.into(PRINTER)),
                    record.get(PRINT_JOB.DATA),
                    record.get(PRINT_JOB.COPIES),
                )
            }

    /** Records that [jobs] were sent to their device [at]. */
    fun sent(
        jobs: Collection<PrintJobId>,
        at: Instant,
    ) {
        dsl
            .update(PRINT_JOB)
            .set(PRINT_JOB.ATTEMPTS, PRINT_JOB.ATTEMPTS.plus(1))
            .set(PRINT_JOB.SENT_AT, at.atUtc())
            .where(PRINT_JOB.ID.`in`(jobs.map { it.value }), PRINT_JOB.STATUS.eq(PrintJobStatus.WAITING.code))
            .execute()
    }

    /**
     * Records how [device]'s job [id] went, if it is still waiting, and clears what it printed. Says
     * whether it was waiting: a repeated acknowledgement changes nothing.
     */
    fun complete(
        id: PrintJobId,
        device: DeviceId,
        status: PrintJobStatus,
        reason: String?,
        at: Instant,
    ): Boolean {
        require(status != PrintJobStatus.WAITING) { "A job completes as printed, failed or expired" }
        return dsl
            .update(PRINT_JOB)
            .set(PRINT_JOB.STATUS, status.code)
            .set(PRINT_JOB.COMPLETED_AT, at.atUtc())
            .set(PRINT_JOB.REASON, reason)
            .setNull(PRINT_JOB.DATA)
            .where(PRINT_JOB.ID.eq(id.value), PRINT_JOB.DEVICE_ID.eq(device.value), PRINT_JOB.STATUS.eq(PrintJobStatus.WAITING.code))
            .execute() == 1
    }

    /** Expires [device]'s jobs still waiting, such as when it is revoked. */
    fun expireAll(
        device: DeviceId,
        reason: String,
        at: Instant,
    ): Int =
        dsl
            .update(PRINT_JOB)
            .set(PRINT_JOB.STATUS, PrintJobStatus.EXPIRED.code)
            .set(PRINT_JOB.COMPLETED_AT, at.atUtc())
            .set(PRINT_JOB.REASON, reason)
            .setNull(PRINT_JOB.DATA)
            .where(PRINT_JOB.DEVICE_ID.eq(device.value), PRINT_JOB.STATUS.eq(PrintJobStatus.WAITING.code))
            .execute()

    /** Expires job [id] if it is still waiting at its expiry. */
    fun expireIfDue(
        id: PrintJobId,
        reason: String,
        at: Instant,
    ): Boolean =
        dsl
            .update(PRINT_JOB)
            .set(PRINT_JOB.STATUS, PrintJobStatus.EXPIRED.code)
            .set(PRINT_JOB.COMPLETED_AT, at.atUtc())
            .set(PRINT_JOB.REASON, reason)
            .setNull(PRINT_JOB.DATA)
            .where(PRINT_JOB.ID.eq(id.value), PRINT_JOB.STATUS.eq(PrintJobStatus.WAITING.code), PRINT_JOB.EXPIRES_AT.le(at.atUtc()))
            .execute() == 1
}

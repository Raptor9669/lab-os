package com.labos.connect.internal.app

import com.github.kagkarlsson.scheduler.SchedulerClient
import com.github.kagkarlsson.scheduler.task.helper.OneTimeTask
import com.labos.connect.PrintJobId
import com.labos.connect.PrinterDetails
import com.labos.connect.PrinterId
import com.labos.connect.Printing
import com.labos.connect.internal.ConnectProperties
import com.labos.connect.internal.db.DeviceRepository
import com.labos.connect.internal.db.PrintJobRepository
import com.labos.connect.internal.db.PrinterRepository
import com.labos.connect.internal.domain.Device
import com.labos.connect.internal.domain.DeviceStatus
import com.labos.connect.internal.domain.Printer
import com.labos.connect.internal.domain.PrinterStatus
import com.labos.platform.ActorContext
import com.labos.platform.Ids
import com.labos.platform.ResourceNotFound
import com.labos.platform.TenantContext
import com.labos.platform.TenantId
import com.labos.platform.nowMicros
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.beans.factory.annotation.Value
import org.springframework.jdbc.datasource.TransactionAwareDataSourceProxy
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.support.TransactionSynchronization
import org.springframework.transaction.support.TransactionSynchronizationManager
import java.time.Clock
import java.util.UUID
import javax.sql.DataSource

/**
 * Print jobs through Lab Connect, for the modules that print (REQ-CONN-003, ADR-042). A job is
 * written in the caller's transaction, with a db-scheduler task naming its tenant that expires it
 * if it is still waiting then, and goes to its device once that transaction commits.
 */
@Service
internal class PrintQueue(
    private val printers: PrinterRepository,
    private val devices: DeviceRepository,
    private val printJobs: PrintJobRepository,
    private val channels: DeviceChannels,
    private val properties: ConnectProperties,
    private val clock: Clock,
    dataSource: DataSource,
    @Qualifier(TASK_BEAN) private val expiry: OneTimeTask<Void>,
    @Value("\${db-scheduler.table-name}") table: String,
) : Printing {
    private val scheduler: SchedulerClient =
        SchedulerClient.Builder
            .create(TransactionAwareDataSourceProxy(dataSource), expiry)
            .tableName(table)
            .build()

    @Transactional(readOnly = true)
    override fun printer(printer: PrinterId): PrinterDetails? =
        takingJobs(printer)?.let { (found, device) -> PrinterDetails(found.id, found.name, found.language, device.siteId) }

    @Transactional(propagation = Propagation.MANDATORY)
    override fun print(
        printer: PrinterId,
        commands: ByteArray,
    ): PrintJobId {
        require(commands.isNotEmpty()) { "A print job prints something" }
        val (found, device) = takingJobs(printer) ?: throw ResourceNotFound("printer")
        val id = PrintJobId(Ids.new())
        val now = clock.nowMicros()
        val expiresAt = now + properties.printJobs.expireAfter
        printJobs.insert(id, device.id, found.id, commands, now, ActorContext.current().userId, expiresAt)
        scheduler.scheduleIfNotExists(expiry.instance(instanceId(TenantContext.current(), id)), expiresAt)
        TransactionSynchronizationManager.registerSynchronization(
            object : TransactionSynchronization {
                override fun afterCommit() = channels.wake(device.id)
            },
        )
        return id
    }

    private fun takingJobs(id: PrinterId): Pair<Printer, Device>? {
        val printer = printers.find(id)?.takeIf { it.status == PrinterStatus.ACTIVE } ?: return null
        val device = devices.find(printer.deviceId)?.takeIf { it.status == DeviceStatus.ACTIVE } ?: return null
        return printer to device
    }

    companion object {
        const val TASK_NAME = "connect.expire-print-job"
        const val TASK_BEAN = "printJobExpiryTask"

        fun instanceId(
            tenant: TenantId,
            job: PrintJobId,
        ): String = "$tenant:$job"

        /** The tenant and job an expiry's instance ID names. */
        fun parse(instanceId: String): Pair<TenantId, PrintJobId> {
            val (tenant, job) = instanceId.split(':', limit = 2)
            return TenantId(UUID.fromString(tenant)) to PrintJobId(UUID.fromString(job))
        }
    }
}

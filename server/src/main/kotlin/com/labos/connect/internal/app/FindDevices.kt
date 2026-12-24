package com.labos.connect.internal.app

import com.labos.connect.PrintJobId
import com.labos.connect.PrinterKind
import com.labos.connect.internal.ConnectPermissions
import com.labos.connect.internal.ConnectProperties
import com.labos.connect.internal.db.DeviceRepository
import com.labos.connect.internal.db.OfflineAlertRepository
import com.labos.connect.internal.db.PrintJobRepository
import com.labos.connect.internal.db.PrinterRepository
import com.labos.connect.internal.domain.Device
import com.labos.connect.internal.domain.Presence
import com.labos.connect.internal.domain.PrintJob
import com.labos.connect.internal.domain.Printer
import com.labos.platform.DeviceId
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import com.labos.platform.SiteDetails
import com.labos.platform.SiteId
import com.labos.platform.Sites
import com.labos.platform.TenantContext
import com.labos.platform.TenantId
import com.labos.platform.Tenants
import org.springframework.stereotype.Service
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock
import java.time.Duration
import java.time.Instant

/** A device as the lab admin sees it (REQ-CONN-005). */
data class DeviceDetails(
    val device: Device,
    val site: SiteDetails,
    val presence: Presence,
    /** The device's clock offset, when it is beyond the tolerance. */
    val clockOffset: Duration?,
    val certificateExpiresAt: Instant?,
    val printers: List<PrinterState>,
    /** When the lab was told it is offline (ADR-121); null while it is online or no one was told. */
    val offlineAlertedAt: Instant? = null,
)

/** A printer, and whether its device is online now. */
data class PrinterState(
    val printer: Printer,
    val online: Boolean,
)

/** What staff see of devices, printers and print jobs, at the sites they work at. */
@Service
internal class FindDevices(
    private val policy: Policy,
    private val tenants: Tenants,
    private val sites: Sites,
    private val devices: DeviceRepository,
    private val printers: PrinterRepository,
    private val printJobs: PrintJobRepository,
    private val alerts: OfflineAlertRepository,
    private val properties: ConnectProperties,
    private val clock: Clock,
    transactionManager: PlatformTransactionManager,
) {
    private val readOnly = TransactionTemplate(transactionManager).apply { isReadOnly = true }

    @Transactional(readOnly = true)
    fun devices(): List<DeviceDetails> {
        policy.require(ConnectPermissions.VIEW_DEVICES, Purpose.CARE)
        return details(devices.all().filter { policy.allows(ConnectPermissions.VIEW_DEVICES, it.siteId) })
    }

    /** [id], as the lab admin who just changed it sees it. */
    @Transactional(readOnly = true)
    fun device(id: DeviceId): DeviceDetails {
        policy.require(ConnectPermissions.VIEW_DEVICES, Purpose.CARE)
        val device =
            devices.find(id)?.takeIf { policy.allows(ConnectPermissions.VIEW_DEVICES, it.siteId) } ?: throw ResourceNotFound("device")
        return details(listOf(device)).single()
    }

    /**
     * Every device of [lab], for our own team in the ops console. It runs inside the lab's tenant
     * context, so row-level security holds as for anyone.
     */
    fun devicesOfLab(lab: TenantId): List<DeviceDetails> {
        policy.require(ConnectPermissions.OVERSEE_DEVICES, Purpose.SUPPORT)
        tenants.find(lab) ?: throw ResourceNotFound("tenant")
        return TenantContext.runAs(lab) { checkNotNull(readOnly.execute { details(devices.all()) }) }
    }

    private fun details(seen: List<Device>): List<DeviceDetails> {
        if (seen.isEmpty()) return emptyList()
        val sites = sites.all().associateBy { it.id }
        val printersOf = printers.activeOf(seen.map { it.id }).groupBy { it.deviceId }
        val expiries = devices.certificateExpiries(seen.map { it.id })
        val alertedAt = alerts.alertedAt(seen.map { it.id })
        val now = clock.instant()
        return seen.map { device ->
            val presence = device.presence(now, properties.channel.offlineAfter)
            DeviceDetails(
                device = device,
                site = sites.getValue(device.siteId),
                presence = presence,
                clockOffset = device.clockOffsetBeyond(properties.channel.clockTolerance),
                certificateExpiresAt = expiries[device.id],
                printers = printersOf[device.id].orEmpty().map { PrinterState(it, presence == Presence.ONLINE) },
                offlineAlertedAt = alertedAt[device.id].takeIf { presence == Presence.OFFLINE },
            )
        }
    }

    /** The printers that take jobs at [site], of [kind] when given. */
    @Transactional(readOnly = true)
    fun printersAt(
        site: SiteId,
        kind: PrinterKind? = null,
    ): List<PrinterState> {
        policy.require(ConnectPermissions.VIEW_PRINTERS, Purpose.CARE)
        sites.find(site)?.takeIf { policy.allows(ConnectPermissions.VIEW_PRINTERS, it.id) } ?: throw ResourceNotFound("site")
        val taking = printers.takingJobsAt(site, kind)
        val now = clock.instant()
        val online =
            taking
                .map { it.deviceId }
                .distinct()
                .associateWith { devices.find(it)?.presence(now, properties.channel.offlineAfter) == Presence.ONLINE }
        return taking.map { PrinterState(it, online.getValue(it.deviceId)) }
    }

    @Transactional(readOnly = true)
    fun printJob(id: PrintJobId): PrintJob {
        policy.require(ConnectPermissions.VIEW_PRINTERS, Purpose.CARE)
        val job = printJobs.find(id) ?: throw ResourceNotFound("print job")
        devices.find(job.deviceId)?.takeIf { policy.allows(ConnectPermissions.VIEW_PRINTERS, it.siteId) }
            ?: throw ResourceNotFound("print job")
        return job
    }
}

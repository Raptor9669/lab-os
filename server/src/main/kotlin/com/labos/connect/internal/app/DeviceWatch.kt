package com.labos.connect.internal.app

import com.github.kagkarlsson.scheduler.SchedulerClient
import com.github.kagkarlsson.scheduler.task.CompletionHandler
import com.github.kagkarlsson.scheduler.task.FailureHandler
import com.github.kagkarlsson.scheduler.task.helper.CustomTask
import com.github.kagkarlsson.scheduler.task.helper.Tasks
import com.labos.connect.internal.ConnectProperties
import com.labos.connect.internal.db.DeviceRepository
import com.labos.connect.internal.db.OfflineAlertRepository
import com.labos.connect.internal.domain.Device
import com.labos.connect.internal.domain.DeviceStatus
import com.labos.connect.internal.domain.OfflineAlertSetting
import com.labos.integration.MessageChannel
import com.labos.integration.MessageNames
import com.labos.integration.Messaging
import com.labos.integration.OutboundMessage
import com.labos.platform.Actor
import com.labos.platform.ActorContext
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.DeviceId
import com.labos.platform.IST
import com.labos.platform.Ids
import com.labos.platform.Labs
import com.labos.platform.Purpose
import com.labos.platform.Sites
import com.labos.platform.TenantContext
import com.labos.platform.TenantId
import com.labos.platform.nowMicros
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.beans.factory.annotation.Value
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.jdbc.datasource.TransactionAwareDataSourceProxy
import org.springframework.stereotype.Component
import org.springframework.stereotype.Service
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.Optional
import java.util.UUID
import javax.sql.DataSource

/**
 * Keeps one watch on each connected device (REQ-CONN-012, ADR-121): a db-scheduler task naming its
 * tenant, so no job scans across labs, which starts at the device's hello and looks again and again
 * until the device is revoked. It is in the database, so it outlives the server the device was on.
 */
@Component
internal class DeviceWatch(
    dataSource: DataSource,
    @Qualifier(TASK_BEAN) private val task: CustomTask<Void>,
    @Value("\${db-scheduler.table-name}") table: String,
    private val properties: ConnectProperties,
) {
    private val client: SchedulerClient =
        SchedulerClient.Builder
            .create(TransactionAwareDataSourceProxy(dataSource), task)
            .tableName(table)
            .build()

    /** Watches [device] of the current lab, seen [at]; one watched already stays as it is. */
    fun start(
        device: DeviceId,
        at: Instant,
    ) {
        client.scheduleIfNotExists(task.instance(instanceId(TenantContext.current(), device)), at + properties.channel.alertAfter)
    }

    companion object {
        const val TASK_NAME = "connect.watch-device"
        const val TASK_BEAN = "deviceWatchTask"

        fun instanceId(
            tenant: TenantId,
            device: DeviceId,
        ): String = "$tenant:${device.value}"

        /** The tenant and device a watch's instance ID names. */
        fun parse(instanceId: String): Pair<TenantId, DeviceId> {
            val (tenant, device) = instanceId.split(':', limit = 2)
            return TenantId(UUID.fromString(tenant)) to DeviceId(UUID.fromString(device))
        }
    }
}

/**
 * Looks at one device (REQ-CONN-012), as the system, in its tenant: it is a job with no user, so it
 * checks no permission. The site's contact gets one email for each time the device goes quiet, once
 * it has been offline for the alert time while the site was open.
 */
@Service
internal class CheckDevice(
    private val devices: DeviceRepository,
    private val alerts: OfflineAlertRepository,
    private val sites: Sites,
    private val labs: Labs,
    private val messaging: Messaging,
    private val properties: ConnectProperties,
    private val auditLog: AuditLog,
    private val clock: Clock,
    transactionManager: PlatformTransactionManager,
) {
    private val transactions = TransactionTemplate(transactionManager)

    /** Tells the lab when it should hear of the device, and says when to look again; null once it is revoked. */
    fun check(
        tenant: TenantId,
        id: DeviceId,
    ): Instant? =
        TenantContext.runAs(tenant) {
            ActorContext.runAs(Actor.SYSTEM) {
                checkNotNull(transactions.execute { Optional.ofNullable(checkInTenant(id)) }).orElse(null)
            }
        }

    private fun checkInTenant(id: DeviceId): Instant? {
        val device = devices.lockAndFind(id)?.takeIf { it.status == DeviceStatus.ACTIVE } ?: return null
        val now = clock.nowMicros()
        val wait = properties.channel.alertAfter
        val lastSeen = device.lastSeenAt ?: return now + wait
        if (now < lastSeen + wait) return lastSeen + wait
        val setting = alerts.setting(device.siteId) ?: return now + wait
        // The hours may change before the site next opens, so it isn't left alone for longer than this.
        val open = setting.hours.openSince(now) ?: return minOf(setting.hours.nextOpening(now) + wait, now + AT_MOST)
        val due = maxOf(lastSeen, open) + wait
        if (now < due) return due
        if (!alerts.alerted(device.id, lastSeen)) alert(device, setting, lastSeen, now)
        return now + wait
    }

    private fun alert(
        device: Device,
        setting: OfflineAlertSetting,
        lastSeen: Instant,
        now: Instant,
    ) {
        val site = checkNotNull(sites.find(device.siteId)) { "A device's site is the lab's" }
        if (!site.open) return
        val message =
            messaging.send(
                OutboundMessage(
                    channel = MessageChannel.EMAIL,
                    recipient = setting.email,
                    template = TEMPLATE,
                    language = LANGUAGE,
                    parameters =
                        mapOf(
                            "labName" to MessageNames.labName(labs.current().legalName),
                            "device" to MessageNames.fit(device.name),
                            "siteName" to MessageNames.fit(site.name),
                            "since" to SINCE.format(lastSeen.atZone(IST)),
                        ),
                ),
            )
        alerts.insert(Ids.new(), device.id, lastSeen, now, message.value)
        auditLog.record(
            AuditEntry(
                "connect.device.offline-alerted",
                EnrolDevice.ENTITY,
                device.id.value,
                Purpose.CARE,
                detail = mapOf("site" to device.siteId.value, "message" to message.value),
            ),
        )
    }

    private companion object {
        const val TEMPLATE = "connect.device-offline"
        const val LANGUAGE = "en"
        val SINCE: DateTimeFormatter = DateTimeFormatter.ofPattern("dd-MM-yyyy HH:mm")
        val AT_MOST: Duration = Duration.ofHours(1)
    }
}

@Configuration(proxyBeanMethods = false)
internal class DeviceWatchConfiguration {
    @Bean(DeviceWatch.TASK_BEAN)
    fun deviceWatchTask(check: CheckDevice): CustomTask<Void> =
        Tasks
            .custom(DeviceWatch.TASK_NAME, Void::class.java)
            .onFailure(FailureHandler.OnFailureRetryLater<Void>(RETRY_DELAY))
            .execute { instance, _ ->
                val (tenant, device) = DeviceWatch.parse(instance.id)
                val next = check.check(tenant, device)
                CompletionHandler { complete, operations ->
                    if (next == null) operations.stop() else operations.reschedule(complete, next)
                }
            }

    private companion object {
        val RETRY_DELAY: Duration = Duration.ofMinutes(1)
    }
}

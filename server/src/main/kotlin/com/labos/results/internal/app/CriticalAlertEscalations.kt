package com.labos.results.internal.app

import com.github.kagkarlsson.scheduler.SchedulerClient
import com.github.kagkarlsson.scheduler.task.FailureHandler
import com.github.kagkarlsson.scheduler.task.helper.OneTimeTask
import com.github.kagkarlsson.scheduler.task.helper.Tasks
import com.labos.integration.MessageChannel
import com.labos.integration.MessageNames
import com.labos.integration.Messaging
import com.labos.integration.OutboundMessage
import com.labos.orders.Visits
import com.labos.platform.Actor
import com.labos.platform.ActorContext
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.Labs
import com.labos.platform.Purpose
import com.labos.platform.Sites
import com.labos.platform.TenantContext
import com.labos.platform.TenantId
import com.labos.platform.nowMicros
import com.labos.results.internal.db.CriticalAlertRepository
import com.labos.results.internal.db.TestResultRepository
import com.labos.results.internal.domain.CriticalAlert
import com.labos.results.internal.domain.CriticalAlertId
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.beans.factory.annotation.Value
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.jdbc.datasource.TransactionAwareDataSourceProxy
import org.springframework.stereotype.Component
import org.springframework.stereotype.Service
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionSynchronizationManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.UUID
import javax.sql.DataSource

/**
 * Schedules an alert's escalation at its due time, when it opens (ADR-088): a db-scheduler task
 * written in the opening transaction, naming the alert's tenant, so no job scans across labs.
 */
@Component
internal class CriticalAlertEscalations(
    dataSource: DataSource,
    @Qualifier(TASK_BEAN) private val task: OneTimeTask<Void>,
    @Value("\${db-scheduler.table-name}") table: String,
) {
    private val client: SchedulerClient =
        SchedulerClient.Builder
            .create(TransactionAwareDataSourceProxy(dataSource), task)
            .tableName(table)
            .build()

    fun schedule(alert: CriticalAlert) {
        check(TransactionSynchronizationManager.isActualTransactionActive()) { "An escalation is scheduled inside a transaction" }
        client.scheduleIfNotExists(task.instance(instanceId(TenantContext.current(), alert.id)), alert.dueAt)
    }

    companion object {
        const val TASK_NAME = "results.escalate-critical-alert"
        const val TASK_BEAN = "criticalAlertEscalationTask"

        fun instanceId(
            tenant: TenantId,
            alert: CriticalAlertId,
        ): String = "$tenant:${alert.value}"

        /** The tenant and alert an escalation's instance ID names. */
        fun parse(instanceId: String): Pair<TenantId, CriticalAlertId> {
            val (tenant, alert) = instanceId.split(':', limit = 2)
            return TenantId(UUID.fromString(tenant)) to CriticalAlertId(UUID.fromString(alert))
        }
    }
}

/**
 * Sends one alert to the lab's escalation contact (REQ-RSLT-016), as the system, in its tenant. It
 * is a job with no user, so it checks no permission. An alert closed, escalated already or not yet
 * due, or a lab without a contact, is left alone: a task can run twice.
 */
@Service
internal class EscalateCriticalAlert(
    private val alerts: CriticalAlertRepository,
    private val results: TestResultRepository,
    private val visits: Visits,
    private val sites: Sites,
    private val labs: Labs,
    private val messaging: Messaging,
    private val auditLog: AuditLog,
    private val clock: Clock,
    transactionManager: PlatformTransactionManager,
) {
    private val transactions = TransactionTemplate(transactionManager)

    fun escalate(
        tenant: TenantId,
        id: CriticalAlertId,
    ): Unit =
        TenantContext.runAs(tenant) {
            ActorContext.runAs(Actor.SYSTEM) {
                transactions.executeWithoutResult { escalateInTenant(id) }
            }
        }

    private fun escalateInTenant(id: CriticalAlertId) {
        val alert = alerts.lockAndFind(id) ?: return
        val now = clock.nowMicros()
        val contact = alerts.policy().escalation ?: return
        if (!alert.overdueUnescalated(now)) return
        val test = checkNotNull(results.find(alert.testResultId)) { "An alert's test result is the lab's" }
        val visit = checkNotNull(visits.find(test.visitId)) { "A test result's visit is the lab's" }
        val site = checkNotNull(sites.find(test.siteId)) { "A test result's site is the lab's" }
        val minutes = Duration.between(alert.openedAt, alert.dueAt).toMinutes()
        val messageId =
            messaging.send(
                OutboundMessage(
                    channel = MessageChannel.SMS,
                    recipient = contact.mobile,
                    template = TEMPLATE,
                    language = LANGUAGE,
                    parameters =
                        mapOf(
                            "labName" to MessageNames.labName(labs.current().legalName),
                            "visit" to visit.number,
                            "siteName" to MessageNames.fit(site.name),
                            "minutes" to minutes.toString(),
                        ),
                ),
            )
        if (!alerts.escalated(id, messageId.value, now)) return
        auditLog.record(
            AuditEntry(
                "results.critical-alert.escalated",
                CriticalAlertTracker.ENTITY,
                id.value,
                Purpose.CARE,
                detail = mapOf("testResult" to alert.testResultId.value, "message" to messageId.value),
            ),
        )
    }

    private companion object {
        const val TEMPLATE = "results.critical-overdue"
        const val LANGUAGE = "en"
    }
}

/**
 * An escalation that fails runs again every minute until it is recorded: a critical value waits for
 * no one. That is safe, because an alert is escalated once however often it runs.
 */
@Configuration(proxyBeanMethods = false)
internal class CriticalAlertEscalationConfiguration {
    @Bean(CriticalAlertEscalations.TASK_BEAN)
    fun criticalAlertEscalationTask(escalate: EscalateCriticalAlert): OneTimeTask<Void> =
        Tasks
            .oneTime(CriticalAlertEscalations.TASK_NAME)
            .onFailure(FailureHandler.OnFailureRetryLater<Void>(RETRY_DELAY))
            .execute { instance, _ ->
                val (tenant, alert) = CriticalAlertEscalations.parse(instance.id)
                escalate.escalate(tenant, alert)
            }

    private companion object {
        val RETRY_DELAY: Duration = Duration.ofMinutes(1)
    }
}

/** Whether the alert is still open at [now], past its due time, and not yet escalated. */
private fun CriticalAlert.overdueUnescalated(now: Instant): Boolean = open && escalatedAt == null && !now.isBefore(dueAt)

package com.labos.results.internal.app

import com.github.kagkarlsson.scheduler.SchedulerClient
import com.github.kagkarlsson.scheduler.task.FailureHandler
import com.github.kagkarlsson.scheduler.task.helper.OneTimeTask
import com.github.kagkarlsson.scheduler.task.helper.Tasks
import com.labos.integration.MessageChannel
import com.labos.integration.MessageNames
import com.labos.integration.Messaging
import com.labos.integration.OutboundMessage
import com.labos.integration.events.MessageFailed
import com.labos.orders.Visits
import com.labos.platform.Actor
import com.labos.platform.ActorContext
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.Labs
import com.labos.platform.Purpose
import com.labos.platform.Sites
import com.labos.platform.TenantContext
import com.labos.platform.TenantEventListener
import com.labos.platform.TenantId
import com.labos.platform.nowMicros
import com.labos.results.internal.db.CriticalAlertRepository
import com.labos.results.internal.db.TestResultRepository
import com.labos.results.internal.domain.CriticalAlert
import com.labos.results.internal.domain.CriticalAlertId
import com.labos.results.internal.domain.EscalationStep
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.beans.factory.annotation.Value
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.jdbc.datasource.TransactionAwareDataSourceProxy
import org.springframework.stereotype.Component
import org.springframework.stereotype.Service
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.annotation.Transactional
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
    private val messages: EscalationMessages,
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
                transactions.executeWithoutResult {
                    val alert = alerts.lockAndFind(id)
                    if (alert?.overdueUnescalated(clock.nowMicros()) == true) messages.send(alert, EscalationStep.FIRST)
                }
            }
        }
}

/**
 * Records that an escalation's message failed for good (REQ-RSLT-036, ADR-146) on its alert, so
 * the board stops saying that someone was told, and while it is still open the lab's second contact is
 * sent it. An alert is held while this runs, so each message fails once however often it is heard.
 */
@Service
internal class EscalationFailures(
    private val alerts: CriticalAlertRepository,
    private val messages: EscalationMessages,
    private val auditLog: AuditLog,
    private val clock: Clock,
) {
    @Transactional
    fun record(event: MessageFailed) {
        val alert = alerts.lockByEscalation(event.messageId.value) ?: return
        val failed = alerts.escalationFailed(alert.id, event.messageId.value, clock.nowMicros()) ?: return
        auditLog.record(
            AuditEntry(
                "results.critical-alert.escalation-failed",
                CriticalAlertTracker.ENTITY,
                alert.id.value,
                Purpose.CARE,
                detail = mapOf("testResult" to alert.testResultId.value, "message" to event.messageId.value, "contact" to failed.code),
            ),
        )
        if (failed == EscalationStep.FIRST && alert.open) messages.send(alert, EscalationStep.SECOND)
    }
}

/** Hears from integration that a message failed for good; most aren't about a critical alert. */
@Component
internal class EscalationMessageListener(
    private val failures: EscalationFailures,
) {
    @TenantEventListener
    fun on(event: MessageFailed) = failures.record(event)
}

/** Queues the message that sends an overdue alert to a contact of the lab's, and records it on the alert. */
@Component
internal class EscalationMessages(
    private val alerts: CriticalAlertRepository,
    private val results: TestResultRepository,
    private val visits: Visits,
    private val sites: Sites,
    private val labs: Labs,
    private val messaging: Messaging,
    private val auditLog: AuditLog,
    private val clock: Clock,
) {
    /** Sends [alert], which the caller holds, to the contact [step] names; nothing when the lab names none. */
    fun send(
        alert: CriticalAlert,
        step: EscalationStep,
    ) {
        val contact = alerts.policy().contact(step) ?: return
        val test = checkNotNull(results.find(alert.testResultId)) { "An alert's test result is the lab's" }
        val visit = checkNotNull(visits.find(test.visitId)) { "A test result's visit is the lab's" }
        val site = checkNotNull(sites.find(test.siteId)) { "A test result's site is the lab's" }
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
                            "minutes" to Duration.between(alert.openedAt, alert.dueAt).toMinutes().toString(),
                        ),
                ),
            )
        check(alerts.escalated(alert.id, step, messageId.value, clock.nowMicros())) { "An alert is sent to each contact once" }
        auditLog.record(
            AuditEntry(
                "results.critical-alert.escalated",
                CriticalAlertTracker.ENTITY,
                alert.id.value,
                Purpose.CARE,
                detail = mapOf("testResult" to alert.testResultId.value, "message" to messageId.value, "contact" to step.code),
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
private fun CriticalAlert.overdueUnescalated(now: Instant): Boolean = open && escalations.isEmpty() && !now.isBefore(dueAt)

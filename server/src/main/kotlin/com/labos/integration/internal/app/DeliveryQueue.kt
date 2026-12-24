package com.labos.integration.internal.app

import com.github.kagkarlsson.scheduler.Scheduler
import com.github.kagkarlsson.scheduler.SchedulerClient
import com.github.kagkarlsson.scheduler.task.FailureHandler
import com.github.kagkarlsson.scheduler.task.helper.OneTimeTask
import com.github.kagkarlsson.scheduler.task.helper.Tasks
import com.labos.integration.MessageId
import com.labos.platform.TenantContext
import com.labos.platform.TenantId
import org.springframework.beans.factory.ObjectProvider
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.beans.factory.annotation.Value
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.jdbc.datasource.TransactionAwareDataSourceProxy
import org.springframework.stereotype.Component
import org.springframework.transaction.support.TransactionSynchronization
import org.springframework.transaction.support.TransactionSynchronizationManager
import java.time.Clock
import java.time.Instant
import java.util.UUID
import javax.sql.DataSource

/**
 * Hands queued messages to db-scheduler, which delivers each one after the queuing transaction
 * commits (implementation guide §5.5, §12.1). The scheduled delivery is written in that same
 * transaction, so a message is delivered exactly when it was queued for good, with no outbox to
 * sweep. The scheduler is woken once the transaction commits, so delivery starts at once.
 */
@Component
internal class DeliveryQueue(
    dataSource: DataSource,
    @Qualifier(TASK_BEAN) private val task: OneTimeTask<Void>,
    @Value("\${db-scheduler.table-name}") table: String,
    private val scheduler: ObjectProvider<Scheduler>,
    private val clock: Clock,
) {
    private val client: SchedulerClient =
        SchedulerClient.Builder
            .create(TransactionAwareDataSourceProxy(dataSource), task)
            .tableName(table)
            .build()

    /** Schedules the delivery of [message], of the current tenant, in the transaction that queued it: for [notBefore], or for now. */
    fun deliver(
        message: MessageId,
        notBefore: Instant? = null,
    ) {
        check(TransactionSynchronizationManager.isActualTransactionActive()) { "A message is queued inside a transaction" }
        val at = maxOf(clock.instant(), notBefore ?: Instant.EPOCH)
        val scheduled = client.scheduleIfNotExists(task.instance(instanceId(TenantContext.current(), message)), at)
        check(scheduled) { "Message $message was scheduled twice" }
        TransactionSynchronizationManager.registerSynchronization(
            object : TransactionSynchronization {
                override fun afterCommit() = scheduler.ifAvailable { it.triggerCheckForDueExecutions() }
            },
        )
    }

    companion object {
        const val TASK_NAME = "integration.deliver-message"
        const val TASK_BEAN = "messageDeliveryTask"

        fun instanceId(
            tenant: TenantId,
            message: MessageId,
        ): String = "$tenant:$message"

        /** The tenant and message a delivery's instance ID names. */
        fun parse(instanceId: String): Pair<TenantId, MessageId> {
            val (tenant, message) = instanceId.split(':', limit = 2)
            return TenantId(UUID.fromString(tenant)) to MessageId(UUID.fromString(message))
        }
    }
}

/**
 * The delivery job. A failed delivery is tried again after [MessagingProperties.firstRetryDelay],
 * then after twice as long each time, [MessagingProperties.retries] times; then the message fails
 * for good and joins the list the ops console shows.
 */
@Configuration(proxyBeanMethods = false)
internal class DeliveryConfiguration {
    @Bean(DeliveryQueue.TASK_BEAN)
    fun messageDeliveryTask(
        deliver: DeliverMessage,
        properties: MessagingProperties,
    ): OneTimeTask<Void> =
        Tasks
            .oneTime(DeliveryQueue.TASK_NAME)
            .onFailure(
                FailureHandler
                    .maxRetries<Void>(properties.retries)
                    .withBackoff(properties.firstRetryDelay, BACKOFF_RATE)
                    .thenRemove { complete ->
                        val (tenant, message) = DeliveryQueue.parse(complete.execution.taskInstance.id)
                        deliver.giveUp(tenant, message)
                    },
            ).execute { instance, _ ->
                val (tenant, message) = DeliveryQueue.parse(instance.id)
                deliver.deliver(tenant, message)
            }

    private companion object {
        const val BACKOFF_RATE = 2.0
    }
}

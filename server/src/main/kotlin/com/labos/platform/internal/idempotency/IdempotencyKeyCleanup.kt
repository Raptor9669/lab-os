package com.labos.platform.internal.idempotency

import com.github.kagkarlsson.scheduler.task.helper.RecurringTask
import com.github.kagkarlsson.scheduler.task.helper.Tasks
import com.github.kagkarlsson.scheduler.task.schedule.Schedules
import com.labos.platform.atUtc
import com.labos.platform.internal.jobs.TenantJobs
import com.labos.platform.nowMicros
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.stereotype.Component
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock

/** Deletes expired idempotency keys, and the responses stored with them, for every tenant. */
@Component
internal class IdempotencyKeyCleanup(
    private val tenantJobs: TenantJobs,
    private val keys: IdempotencyKeyRepository,
    private val clock: Clock,
    transactionManager: PlatformTransactionManager,
) {
    private val transactions = TransactionTemplate(transactionManager)

    fun deleteExpiredKeys() =
        tenantJobs.forEachTenant(TASK_NAME) {
            transactions.execute { keys.deleteExpired(clock.nowMicros().atUtc()) }
        }

    companion object {
        const val TASK_NAME = "platform.idempotency-cleanup"
    }
}

@Configuration(proxyBeanMethods = false)
internal class IdempotencyConfiguration {
    @Bean
    fun idempotencyCleanupTask(
        cleanup: IdempotencyKeyCleanup,
        properties: IdempotencyProperties,
    ): RecurringTask<Void> =
        Tasks
            .recurring(IdempotencyKeyCleanup.TASK_NAME, Schedules.fixedDelay(properties.cleanupInterval))
            .execute { _, _ -> cleanup.deleteExpiredKeys() }
}

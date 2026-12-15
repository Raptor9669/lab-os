package com.labos.connect.internal.app

import com.github.kagkarlsson.scheduler.task.FailureHandler
import com.github.kagkarlsson.scheduler.task.helper.OneTimeTask
import com.github.kagkarlsson.scheduler.task.helper.Tasks
import com.labos.connect.PrintJobId
import com.labos.connect.internal.db.PrintJobRepository
import com.labos.platform.Actor
import com.labos.platform.ActorContext
import com.labos.platform.TenantContext
import com.labos.platform.TenantId
import com.labos.platform.nowMicros
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.stereotype.Service
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock
import java.time.Duration

/**
 * Expires a print job its device didn't take in time (REQ-CONN-003), as the system, in its tenant.
 * It is a job with no user, so it checks no permission. A job that printed, failed or expired
 * already is left alone: the task can run twice.
 */
@Service
internal class ExpirePrintJob(
    private val printJobs: PrintJobRepository,
    private val clock: Clock,
    transactionManager: PlatformTransactionManager,
) {
    private val transactions = TransactionTemplate(transactionManager)

    /** Says whether the job was still waiting, and so expired now. */
    fun expire(
        tenant: TenantId,
        job: PrintJobId,
    ): Boolean =
        TenantContext.runAs(tenant) {
            ActorContext.runAs(Actor.SYSTEM) {
                transactions.execute { printJobs.expireIfDue(job, REASON, clock.nowMicros()) } == true
            }
        }

    private companion object {
        const val REASON = "The device didn't take the job in time"
    }
}

@Configuration(proxyBeanMethods = false)
internal class PrintJobExpiryConfiguration {
    @Bean(PrintQueue.TASK_BEAN)
    fun printJobExpiryTask(expire: ExpirePrintJob): OneTimeTask<Void> =
        Tasks
            .oneTime(PrintQueue.TASK_NAME)
            .onFailure(FailureHandler.OnFailureRetryLater<Void>(RETRY_DELAY))
            .execute { instance, _ ->
                val (tenant, job) = PrintQueue.parse(instance.id)
                expire.expire(tenant, job)
            }

    private companion object {
        val RETRY_DELAY: Duration = Duration.ofMinutes(1)
    }
}

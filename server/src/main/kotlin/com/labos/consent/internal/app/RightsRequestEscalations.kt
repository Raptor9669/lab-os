package com.labos.consent.internal.app

import com.github.kagkarlsson.scheduler.SchedulerClient
import com.github.kagkarlsson.scheduler.task.FailureHandler
import com.github.kagkarlsson.scheduler.task.helper.OneTimeTask
import com.github.kagkarlsson.scheduler.task.helper.Tasks
import com.labos.consent.events.RightsRequestEscalated
import com.labos.consent.internal.db.EscalationStage
import com.labos.consent.internal.db.RightsRequestRepository
import com.labos.consent.internal.domain.RightsRequest
import com.labos.platform.Actor
import com.labos.platform.ActorContext
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.Ids
import com.labos.platform.Purpose
import com.labos.platform.TenantContext
import com.labos.platform.TenantId
import com.labos.platform.nowMicros
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.beans.factory.annotation.Value
import org.springframework.context.ApplicationEventPublisher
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
import java.util.UUID
import javax.sql.DataSource

/**
 * Schedules a rights request's two escalations when it opens (ADR-033): due soon, the escalation
 * lead before its deadline, and overdue, at its deadline. Each is a db-scheduler task written in
 * the opening transaction, naming the request's tenant, so no job ever scans across labs.
 */
@Component
internal class RightsRequestEscalations(
    dataSource: DataSource,
    @Qualifier(TASK_BEAN) private val task: OneTimeTask<Void>,
    @Value("\${db-scheduler.table-name}") table: String,
    private val properties: RightsRequestProperties,
) {
    private val client: SchedulerClient =
        SchedulerClient.Builder
            .create(TransactionAwareDataSourceProxy(dataSource), task)
            .tableName(table)
            .build()

    fun schedule(request: RightsRequest) {
        check(TransactionSynchronizationManager.isActualTransactionActive()) { "Escalations are scheduled inside a transaction" }
        val tenant = TenantContext.current()
        client.scheduleIfNotExists(
            task.instance(instanceId(tenant, request.id, EscalationStage.DUE_SOON)),
            request.dueAt - properties.escalationLead,
        )
        client.scheduleIfNotExists(task.instance(instanceId(tenant, request.id, EscalationStage.OVERDUE)), request.dueAt)
    }

    companion object {
        const val TASK_NAME = "consent.escalate-rights-request"
        const val TASK_BEAN = "rightsRequestEscalationTask"

        fun instanceId(
            tenant: TenantId,
            request: UUID,
            stage: EscalationStage,
        ): String = "$tenant:$request:${stage.code}"

        /** The tenant, request and stage an escalation's instance ID names. */
        fun parse(instanceId: String): Triple<TenantId, UUID, EscalationStage> {
            val (tenant, request, stage) = instanceId.split(':', limit = 3)
            return Triple(TenantId(UUID.fromString(tenant)), UUID.fromString(request), EscalationStage.fromCode(stage))
        }
    }
}

/**
 * Escalates one request, as the system, in its tenant. It is a job with no user, so it checks no
 * permission. A closed request, or a stage recorded already, is left alone: a task can run twice.
 */
@Service
internal class EscalateRightsRequest(
    private val requests: RightsRequestRepository,
    private val events: ApplicationEventPublisher,
    private val auditLog: AuditLog,
    private val clock: Clock,
    transactionManager: PlatformTransactionManager,
) {
    private val transactions = TransactionTemplate(transactionManager)

    fun escalate(
        tenant: TenantId,
        id: UUID,
        stage: EscalationStage,
    ): Unit =
        TenantContext.runAs(tenant) {
            ActorContext.runAs(Actor.SYSTEM) {
                transactions.executeWithoutResult {
                    val request = requests.find(id)
                    val now = clock.nowMicros()
                    if (request != null && requests.markEscalated(id, stage, now)) {
                        events.publishEvent(
                            RightsRequestEscalated(Ids.new(), tenant, now, id, request.patientId, request.type.code, stage.code),
                        )
                        auditLog.record(
                            AuditEntry(
                                action = "consent.rights-request.escalated",
                                entityType = RightsRequestIntake.ENTITY,
                                entityId = id,
                                purpose = Purpose.STATUTORY,
                                detail =
                                    mapOf(
                                        "patientId" to request.patientId.value,
                                        "stage" to stage.code,
                                        "dueAt" to request.dueAt.toString(),
                                    ),
                            ),
                        )
                    }
                }
            }
        }
}

/**
 * An escalation that fails is never given up: it runs again every five minutes until it is
 * recorded. That is safe, because each stage is recorded once however often it runs.
 */
@Configuration(proxyBeanMethods = false)
internal class RightsRequestEscalationConfiguration {
    @Bean(RightsRequestEscalations.TASK_BEAN)
    fun rightsRequestEscalationTask(escalate: EscalateRightsRequest): OneTimeTask<Void> =
        Tasks
            .oneTime(RightsRequestEscalations.TASK_NAME)
            .onFailure(FailureHandler.OnFailureRetryLater<Void>(RETRY_DELAY))
            .execute { instance, _ ->
                val (tenant, request, stage) = RightsRequestEscalations.parse(instance.id)
                escalate.escalate(tenant, request, stage)
            }

    private companion object {
        val RETRY_DELAY: Duration = Duration.ofMinutes(5)
    }
}

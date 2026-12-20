package com.labos.consent.internal.app

import com.github.kagkarlsson.scheduler.SchedulerClient
import com.github.kagkarlsson.scheduler.task.FailureHandler
import com.github.kagkarlsson.scheduler.task.helper.OneTimeTask
import com.github.kagkarlsson.scheduler.task.helper.Tasks
import com.labos.consent.internal.db.BreachRecipientRepository
import com.labos.consent.internal.db.CaptureRepository
import com.labos.consent.internal.db.NoticeRepository
import com.labos.consent.internal.db.SettledRecipient
import com.labos.consent.internal.domain.PatientNotice
import com.labos.identity.Patients
import com.labos.integration.MessageChannel
import com.labos.integration.MessageId
import com.labos.integration.MessageNames
import com.labos.integration.Messaging
import com.labos.integration.OutboundMessage
import com.labos.integration.events.MessageFailed
import com.labos.integration.events.MessageSent
import com.labos.platform.Actor
import com.labos.platform.ActorContext
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.Ids
import com.labos.platform.Purpose
import com.labos.platform.TenantContext
import com.labos.platform.TenantEventListener
import com.labos.platform.TenantId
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
import java.util.UUID
import javax.sql.DataSource

/**
 * Schedules the messages to an incident's affected patients (REQ-CONS-009, ADR-034): a db-scheduler
 * task written in the transaction that added them, naming the incident's tenant, so no job scans
 * across labs. Each batch of patients added gets a task of its own.
 */
@Component
internal class BreachPatientMessages(
    dataSource: DataSource,
    @Qualifier(TASK_BEAN) private val task: OneTimeTask<Void>,
    @Value("\${db-scheduler.table-name}") table: String,
    private val clock: Clock,
) {
    private val client: SchedulerClient =
        SchedulerClient.Builder
            .create(TransactionAwareDataSourceProxy(dataSource), task)
            .tableName(table)
            .build()

    fun schedule(breachId: UUID) {
        check(TransactionSynchronizationManager.isActualTransactionActive()) { "Breach messages are scheduled inside a transaction" }
        client.scheduleIfNotExists(task.instance(instanceId(TenantContext.current(), breachId, Ids.new())), clock.instant())
    }

    companion object {
        const val TASK_NAME = "consent.tell-breach-patients"
        const val TASK_BEAN = "breachPatientsTask"

        fun instanceId(
            tenant: TenantId,
            breachId: UUID,
            batch: UUID,
        ): String = "$tenant:$breachId:$batch"

        /** The tenant and incident a task's instance ID names. */
        fun parse(instanceId: String): Pair<TenantId, UUID> {
            val (tenant, breach) = instanceId.split(':', limit = 3)
            return TenantId(UUID.fromString(tenant)) to UUID.fromString(breach)
        }
    }
}

/**
 * Writes an incident's waiting patients their message, as the system, in its tenant: each gets the
 * breach notice message by SMS to the first number on their record, in the language they last
 * consented in, with a new link to their privacy page. A patient without a number is marked
 * unreachable, for the lab to reach another way. A patient counts as told only once the provider
 * takes their message ([SettleBreachMessages]). Messages are written in batches, each in a
 * transaction of its own, so a failure loses nothing and nobody is written to twice.
 */
@Service
internal class SendBreachMessages(
    private val recipients: BreachRecipientRepository,
    private val notices: NoticeRepository,
    private val captures: CaptureRepository,
    private val patients: Patients,
    private val privacyLinks: PrivacyLinks,
    private val messaging: Messaging,
    private val properties: BreachProperties,
    private val auditLog: AuditLog,
    transactionManager: PlatformTransactionManager,
) {
    private val transactions = TransactionTemplate(transactionManager)

    fun send(
        tenant: TenantId,
        breachId: UUID,
    ): Unit =
        TenantContext.runAs(tenant) {
            ActorContext.runAs(Actor.SYSTEM) {
                while (transactions.execute { sendBatch(breachId) } == true) {
                    // Each batch commits before the next is claimed.
                }
            }
        }

    /** Tells one batch of incident [breachId]'s waiting patients; false when none was waiting. */
    private fun sendBatch(breachId: UUID): Boolean {
        val waiting = recipients.claimWaiting(breachId, properties.sendBatch)
        if (waiting.isEmpty()) return false
        val labName =
            MessageNames.labName(
                checkNotNull(notices.latestVersion(PatientNotice.TEMPLATE)) { "Patients are added only once a notice is published" }
                    .details
                    .fiduciaryName,
            )
        val ids = waiting.map { it.patientId }
        val mobiles = patients.mobiles(ids)
        val languages = captures.latestLanguages(ids)
        waiting.forEach { recipient ->
            val patient = recipient.patientId
            val mobile = mobiles[patient]?.firstOrNull()
            val detail = mutableMapOf<String, Any>("patientId" to patient.value)
            if (mobile == null) {
                recipients.markUnreachable(recipient.id)
                audit(breachId, "consent.breach.patient-unreachable", detail)
            } else {
                val message =
                    messaging.send(
                        OutboundMessage(
                            channel = MessageChannel.SMS,
                            recipient = mobile.digits,
                            template = TEMPLATE,
                            language = languages[patient] ?: DEFAULT_LANGUAGE,
                            parameters = mapOf("labName" to labName, "link" to privacyLinks.issue(patient)),
                            // The link is the patient's credential, so the outbox forgets it once it is sent.
                            sensitive = true,
                        ),
                    )
                recipients.markQueued(recipient.id, message)
                audit(breachId, "consent.breach.patient-message-queued", detail + ("messageId" to message.value))
            }
        }
        return true
    }

    private fun audit(
        breachId: UUID,
        action: String,
        detail: Map<String, Any>,
    ) {
        auditLog.record(
            AuditEntry(
                action = action,
                entityType = BreachRegister.ENTITY,
                entityId = breachId,
                purpose = Purpose.STATUTORY,
                detail = detail,
            ),
        )
    }

    companion object {
        const val TEMPLATE = "consent.breach-notice"
        private const val DEFAULT_LANGUAGE = "en"
    }
}

/**
 * What became of a patient's breach message (REQ-CONS-009): once the provider takes it the patient
 * is told; if it fails for good they are unreachable, and the lab tells them another way.
 */
@Service
internal class SettleBreachMessages(
    private val recipients: BreachRecipientRepository,
    private val auditLog: AuditLog,
) {
    @Transactional
    fun sent(event: MessageSent) {
        val told = recipients.markTold(event.messageId, event.occurredAt) ?: return
        audit(told, "consent.breach.patient-told", event.messageId)
    }

    @Transactional
    fun failed(event: MessageFailed) {
        val unreachable = recipients.markFailed(event.messageId) ?: return
        audit(unreachable, "consent.breach.patient-unreachable", event.messageId)
    }

    private fun audit(
        recipient: SettledRecipient,
        action: String,
        message: MessageId,
    ) {
        auditLog.record(
            AuditEntry(
                action = action,
                entityType = BreachRegister.ENTITY,
                entityId = recipient.breachId,
                purpose = Purpose.STATUTORY,
                detail = mapOf("patientId" to recipient.patientId.value, "messageId" to message.value),
            ),
        )
    }
}

/** Hears from integration that a message was sent, or failed for good; most aren't about a breach. */
@Component
internal class BreachMessageListener(
    private val settle: SettleBreachMessages,
) {
    @TenantEventListener
    fun on(event: MessageSent) = settle.sent(event)

    @TenantEventListener
    fun on(event: MessageFailed) = settle.failed(event)
}

/**
 * A batch that fails is never given up: it runs again every five minutes until its patients are
 * told. That is safe, because each patient is told once however often it runs.
 */
@Configuration(proxyBeanMethods = false)
internal class BreachPatientMessagesConfiguration {
    @Bean(BreachPatientMessages.TASK_BEAN)
    fun breachPatientsTask(send: SendBreachMessages): OneTimeTask<Void> =
        Tasks
            .oneTime(BreachPatientMessages.TASK_NAME)
            .onFailure(FailureHandler.OnFailureRetryLater<Void>(RETRY_DELAY))
            .execute { instance, _ ->
                val (tenant, breach) = BreachPatientMessages.parse(instance.id)
                send.send(tenant, breach)
            }

    private companion object {
        val RETRY_DELAY: Duration = Duration.ofMinutes(5)
    }
}

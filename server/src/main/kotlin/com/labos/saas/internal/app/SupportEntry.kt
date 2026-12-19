package com.labos.saas.internal.app

import com.github.kagkarlsson.scheduler.SchedulerClient
import com.github.kagkarlsson.scheduler.task.FailureHandler
import com.github.kagkarlsson.scheduler.task.helper.OneTimeTask
import com.github.kagkarlsson.scheduler.task.helper.Tasks
import com.labos.platform.Actor
import com.labos.platform.ActorContext
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.Purpose
import com.labos.platform.SupportAccess
import com.labos.platform.SupportGrant
import com.labos.platform.TenantContext
import com.labos.platform.TenantId
import com.labos.platform.nowMicros
import com.labos.saas.internal.db.SupportSessionRepository
import com.labos.saas.internal.domain.SupportSession
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.jdbc.datasource.TransactionAwareDataSourceProxy
import org.springframework.stereotype.Component
import org.springframework.stereotype.Service
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionSynchronizationManager
import org.springframework.transaction.support.TransactionTemplate
import org.springframework.web.util.UriComponentsBuilder
import java.net.URI
import java.time.Clock
import java.time.Duration
import java.util.UUID
import javax.sql.DataSource

/** Support sessions' settings, under `labos.saas.support` (ADR-089). */
@ConfigurationProperties("labos.saas.support")
internal data class SupportProperties(
    /** The staff web's public address, such as `https://app.example.in`, where an entry link leads. */
    val staffWebUrl: URI,
) {
    init {
        require(staffWebUrl.isAbsolute && staffWebUrl.scheme in setOf("http", "https")) {
            "labos.saas.support.staff-web-url must be an absolute http(s) URL"
        }
    }

    /** The link that lets an operator into [lab] by session [sessionId], with its entry [code]. */
    fun entryLink(
        lab: TenantId,
        sessionId: UUID,
        code: String,
    ): URI =
        UriComponentsBuilder
            .fromUri(staffWebUrl)
            .path(SupportAccess.ENTRY_PATH)
            .queryParam("tenant", lab.value)
            .queryParam("session", sessionId)
            .queryParam("code", code)
            .build()
            .toUri()
}

/**
 * Checks support sessions for the platform (ADR-089): redeeming an entry code, once, and checking a
 * session is still active before each of its requests.
 */
@Service
internal class SupportAccessService(
    private val sessions: SupportSessionRepository,
    private val auditLog: AuditLog,
    private val clock: Clock,
    transactionManager: PlatformTransactionManager,
) : SupportAccess {
    private val transactions = TransactionTemplate(transactionManager)
    private val readOnly = TransactionTemplate(transactionManager).apply { isReadOnly = true }

    override fun enter(
        sessionId: UUID,
        code: String,
    ): SupportGrant? =
        transactions.execute {
            val session = sessions.lockAndFind(sessionId) ?: return@execute null
            val (hash, expiresAt) = sessions.entry(sessionId) ?: return@execute null
            val now = clock.nowMicros()
            if (!session.activeAt(now) || !now.isBefore(expiresAt) || !EntryCodes.matches(code, hash)) return@execute null
            sessions.clearEntry(sessionId)
            val grant = session.grant()
            ActorContext.runAs(Actor.support(grant)) {
                auditLog.record(AuditEntry("saas.support-session.entered", ENTITY, session.id, Purpose.SUPPORT))
            }
            grant
        }

    override fun active(sessionId: UUID): SupportGrant? =
        readOnly.execute { sessions.find(sessionId)?.takeIf { it.activeAt(clock.instant()) }?.grant() }

    private companion object {
        const val ENTITY = "saas.support-session"
    }
}

/**
 * Schedules a session's end when it is approved: a db-scheduler task at its end time, written in
 * the approving transaction, naming the session's tenant, so no job scans across labs.
 */
@Component
internal class SupportEndScheduler(
    dataSource: DataSource,
    @Qualifier(TASK_BEAN) private val task: OneTimeTask<Void>,
    @Value("\${db-scheduler.table-name}") table: String,
) {
    private val client: SchedulerClient =
        SchedulerClient.Builder
            .create(TransactionAwareDataSourceProxy(dataSource), task)
            .tableName(table)
            .build()

    fun schedule(session: SupportSession) {
        check(TransactionSynchronizationManager.isActualTransactionActive()) { "A session's end is scheduled inside a transaction" }
        client.scheduleIfNotExists(task.instance(instanceId(TenantContext.current(), session.id)), checkNotNull(session.endsAt))
    }

    companion object {
        const val TASK_NAME = "saas.end-support-session"
        const val TASK_BEAN = "supportSessionEndTask"

        fun instanceId(
            tenant: TenantId,
            session: UUID,
        ): String = "$tenant:$session"

        fun parse(instanceId: String): Pair<TenantId, UUID> {
            val (tenant, session) = instanceId.split(':', limit = 2)
            return TenantId(UUID.fromString(tenant)) to UUID.fromString(session)
        }
    }
}

/** Records a session ended at its time, as the system, in its tenant. A session ended already is left alone. */
@Service
internal class ExpireSupportSession(
    private val sessions: SupportSessionRepository,
    private val endings: SupportEndings,
    transactionManager: PlatformTransactionManager,
) {
    private val transactions = TransactionTemplate(transactionManager)

    fun expire(
        tenant: TenantId,
        id: UUID,
    ): Unit =
        TenantContext.runAs(tenant) {
            ActorContext.runAs(Actor.SYSTEM) {
                transactions.executeWithoutResult { sessions.lockAndFind(id)?.let(endings::expire) }
            }
        }
}

/** A session's end that fails to record runs again every minute until it is recorded. */
@Configuration(proxyBeanMethods = false)
internal class SupportEndConfiguration {
    @Bean(SupportEndScheduler.TASK_BEAN)
    fun supportSessionEndTask(expire: ExpireSupportSession): OneTimeTask<Void> =
        Tasks
            .oneTime(SupportEndScheduler.TASK_NAME)
            .onFailure(FailureHandler.OnFailureRetryLater<Void>(RETRY_DELAY))
            .execute { instance, _ ->
                val (tenant, session) = SupportEndScheduler.parse(instance.id)
                expire.expire(tenant, session)
            }

    private companion object {
        val RETRY_DELAY: Duration = Duration.ofMinutes(1)
    }
}

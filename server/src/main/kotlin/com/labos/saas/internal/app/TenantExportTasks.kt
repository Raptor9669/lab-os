package com.labos.saas.internal.app

import com.github.kagkarlsson.scheduler.SchedulerClient
import com.github.kagkarlsson.scheduler.task.FailureHandler
import com.github.kagkarlsson.scheduler.task.helper.OneTimeTask
import com.github.kagkarlsson.scheduler.task.helper.Tasks
import com.labos.platform.Actor
import com.labos.platform.ActorContext
import com.labos.platform.AuditEntry
import com.labos.platform.AuditLog
import com.labos.platform.ExportStore
import com.labos.platform.Ids
import com.labos.platform.Purpose
import com.labos.platform.TenantContext
import com.labos.platform.TenantExporter
import com.labos.platform.TenantId
import com.labos.platform.nowMicros
import com.labos.saas.events.TenantExportReady
import com.labos.saas.internal.db.TenantExportRepository
import com.labos.saas.internal.domain.ExportFile
import com.labos.saas.internal.domain.ExportStatus
import com.labos.saas.internal.domain.TenantExport
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.beans.factory.annotation.Value
import org.springframework.context.ApplicationEventPublisher
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.event.EventListener
import org.springframework.jdbc.datasource.TransactionAwareDataSourceProxy
import org.springframework.stereotype.Component
import org.springframework.stereotype.Service
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionSynchronizationManager
import org.springframework.transaction.support.TransactionTemplate
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.Path
import java.security.DigestInputStream
import java.security.MessageDigest
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.UUID
import javax.sql.DataSource

/** Schedules an export's preparation, at once, and its expiry, at the end of its 7 days (ADR-091). */
@Component
internal class TenantExportScheduler(
    dataSource: DataSource,
    @Qualifier(PREPARE_BEAN) private val prepareTask: OneTimeTask<Void>,
    @Qualifier(EXPIRE_BEAN) private val expireTask: OneTimeTask<Void>,
    @Value("\${db-scheduler.table-name}") table: String,
    private val clock: Clock,
) {
    private val client: SchedulerClient =
        SchedulerClient.Builder
            .create(TransactionAwareDataSourceProxy(dataSource), prepareTask, expireTask)
            .tableName(table)
            .build()

    fun prepare(export: UUID) = schedule(prepareTask, export, clock.instant())

    fun expire(
        export: UUID,
        at: Instant,
    ) = schedule(expireTask, export, at)

    private fun schedule(
        task: OneTimeTask<Void>,
        export: UUID,
        at: Instant,
    ) {
        check(TransactionSynchronizationManager.isActualTransactionActive()) { "An export's task is scheduled inside a transaction" }
        client.scheduleIfNotExists(task.instance(instanceId(TenantContext.current(), export)), at)
    }

    companion object {
        const val PREPARE_TASK = "saas.prepare-tenant-export"
        const val PREPARE_BEAN = "tenantExportPrepareTask"
        const val EXPIRE_TASK = "saas.expire-tenant-export"
        const val EXPIRE_BEAN = "tenantExportExpireTask"

        fun instanceId(
            tenant: TenantId,
            export: UUID,
        ): String = "$tenant:$export"

        fun parse(instanceId: String): Pair<TenantId, UUID> {
            val (tenant, export) = instanceId.split(':', limit = 2)
            return TenantId(UUID.fromString(tenant)) to UUID.fromString(export)
        }
    }
}

/**
 * Prepares an export as the system, in its lab: writes the zip to a temporary file, moves it into
 * the exports store and records it ready, or failed. A failed export isn't retried: the lab admin
 * sees it failed and may ask again. If the server stops part-way, the task runs again from the
 * start, and an export no longer being prepared is left alone.
 */
@Service
internal class PrepareTenantExport(
    private val exports: TenantExportRepository,
    private val exporter: TenantExporter,
    private val store: ExportStore,
    private val auditLog: AuditLog,
    private val events: ApplicationEventPublisher,
    private val clock: Clock,
    transactionManager: PlatformTransactionManager,
) {
    private val transactions = TransactionTemplate(transactionManager)
    private val readOnly = TransactionTemplate(transactionManager).apply { isReadOnly = true }

    fun prepare(
        tenant: TenantId,
        id: UUID,
    ): Unit =
        TenantContext.runAs(tenant) {
            ActorContext.runAs(Actor.SYSTEM) {
                val export = readOnly.execute { exports.find(id) }
                if (export?.status == ExportStatus.PREPARING) build(export)
            }
        }

    private fun build(export: TenantExport) {
        val temp = Files.createTempFile("labos-export-", ".zip")
        try {
            val summary = exporter.write(temp)
            val sha256 = sha256Of(temp)
            val name = "${export.id}.zip"
            val size = store.put(name, temp)
            finish(export.id) { it.ready(ExportFile(name, size, sha256, summary.files, summary.rows), clock.nowMicros()) }
        } catch (
            @Suppress("TooGenericExceptionCaught") failure: Exception,
        ) {
            // The kind of error and where it arose, never its message: an error from the data may quote it.
            log.error(
                "Tenant export {} failed: {} at {}",
                export.id,
                failure.javaClass.name,
                failure.stackTrace.take(STACK_FRAMES).joinToString(" < "),
            )
            finish(export.id) { it.failed(clock.nowMicros()) }
        } finally {
            Files.deleteIfExists(temp)
        }
    }

    private fun finish(
        id: UUID,
        outcome: (TenantExport) -> TenantExport,
    ) {
        transactions.executeWithoutResult {
            val export = exports.lockAndFind(id)?.takeIf { it.status == ExportStatus.PREPARING } ?: return@executeWithoutResult
            val finished = outcome(export)
            exports.update(finished)
            if (finished.status == ExportStatus.READY) {
                val file = checkNotNull(finished.file)
                val expiresAt = checkNotNull(finished.expiresAt)
                audit("saas.tenant-export.ready", id, mapOf("files" to file.files, "rows" to file.rows, "sizeBytes" to file.sizeBytes))
                events.publishEvent(TenantExportReady(Ids.new(), TenantContext.current(), checkNotNull(finished.readyAt), id, expiresAt))
            } else {
                audit("saas.tenant-export.failed", id, emptyMap())
            }
        }
    }

    private fun audit(
        action: String,
        id: UUID,
        detail: Map<String, Any>,
    ) = auditLog.record(AuditEntry(action, ENTITY, id, Purpose.STATUTORY, detail = detail))

    private fun sha256Of(file: Path): ByteArray {
        val digest = MessageDigest.getInstance("SHA-256")
        DigestInputStream(Files.newInputStream(file), digest).use { it.transferTo(OutputStream.nullOutputStream()) }
        return digest.digest()
    }

    private companion object {
        const val ENTITY = "saas.tenant-export"
        const val STACK_FRAMES = 8
        val log = LoggerFactory.getLogger(PrepareTenantExport::class.java)
    }
}

/**
 * Schedules a ready export's expiry in the transaction that records it ready. A listener, so that
 * preparing, which the scheduler's tasks run, needn't hold the scheduler.
 */
@Component
internal class TenantExportExpiryScheduling(
    private val scheduler: TenantExportScheduler,
) {
    @EventListener
    fun on(ready: TenantExportReady) = scheduler.expire(ready.exportId, ready.expiresAt)
}

/** Deletes a ready export's file at the end of its 7 days, as the system, and records it expired. */
@Service
internal class ExpireTenantExport(
    private val exports: TenantExportRepository,
    private val store: ExportStore,
    private val auditLog: AuditLog,
    private val clock: Clock,
    transactionManager: PlatformTransactionManager,
) {
    private val transactions = TransactionTemplate(transactionManager)

    fun expire(
        tenant: TenantId,
        id: UUID,
    ): Unit =
        TenantContext.runAs(tenant) {
            ActorContext.runAs(Actor.SYSTEM) {
                transactions.executeWithoutResult {
                    val export = exports.lockAndFind(id)?.takeIf { it.status == ExportStatus.READY } ?: return@executeWithoutResult
                    store.delete(checkNotNull(export.file).name)
                    exports.update(export.expired(clock.nowMicros()))
                    auditLog.record(AuditEntry("saas.tenant-export.expired", "saas.tenant-export", id, Purpose.STATUTORY))
                }
            }
        }
}

/** An export's expiry that fails runs again every minute; its preparation records its own failure. */
@Configuration(proxyBeanMethods = false)
internal class TenantExportTaskConfiguration {
    @Bean(TenantExportScheduler.PREPARE_BEAN)
    fun tenantExportPrepareTask(prepare: PrepareTenantExport): OneTimeTask<Void> =
        Tasks
            .oneTime(TenantExportScheduler.PREPARE_TASK)
            .execute { instance, _ ->
                val (tenant, export) = TenantExportScheduler.parse(instance.id)
                prepare.prepare(tenant, export)
            }

    @Bean(TenantExportScheduler.EXPIRE_BEAN)
    fun tenantExportExpireTask(expire: ExpireTenantExport): OneTimeTask<Void> =
        Tasks
            .oneTime(TenantExportScheduler.EXPIRE_TASK)
            .onFailure(FailureHandler.OnFailureRetryLater<Void>(RETRY_DELAY))
            .execute { instance, _ ->
                val (tenant, export) = TenantExportScheduler.parse(instance.id)
                expire.expire(tenant, export)
            }

    private companion object {
        val RETRY_DELAY: Duration = Duration.ofMinutes(1)
    }
}

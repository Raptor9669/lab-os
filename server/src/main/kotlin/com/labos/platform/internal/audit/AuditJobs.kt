package com.labos.platform.internal.audit

import com.github.kagkarlsson.scheduler.task.helper.RecurringTask
import com.github.kagkarlsson.scheduler.task.helper.Tasks
import com.github.kagkarlsson.scheduler.task.schedule.Schedules
import com.labos.platform.Actor
import com.labos.platform.ActorContext
import com.labos.platform.IST
import com.labos.platform.TenantContext
import com.labos.platform.TenantId
import com.labos.platform.internal.audit.AuditProperties.AnchorStoreType
import com.labos.platform.internal.db.TenantRepository
import org.slf4j.LoggerFactory
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.stereotype.Component
import tools.jackson.databind.json.JsonMapper
import java.time.LocalTime

/**
 * Runs the audit jobs across tenants (implementation guide §5.5): it loops over them and sets each
 * tenant before that tenant's transactions start. One tenant's failure never stops the others.
 */
@Component
internal class AuditJobRunner(
    private val tenants: TenantRepository,
    private val sealer: AuditSealer,
    private val anchoring: AuditAnchoring,
    private val properties: AuditProperties,
) {
    fun sealAllTenants() =
        forEachTenant("seal") {
            do {
                val sealed = sealer.sealNextBatch()
            } while (sealed == properties.sealingBatchSize)
        }

    fun anchorAllTenants() = forEachTenant("anchor") { anchoring.anchorChainHead() }

    private fun forEachTenant(
        job: String,
        work: () -> Unit,
    ) {
        tenants.idsWithData().forEach { tenantId ->
            try {
                runFor(tenantId, work)
            } catch (exception: Exception) {
                log.error("Audit {} job failed for tenant {}", job, tenantId, exception)
            }
        }
    }

    private fun runFor(
        tenantId: TenantId,
        work: () -> Unit,
    ) = TenantContext.runAs(tenantId) { ActorContext.runAs(Actor.SYSTEM, work) }

    private companion object {
        val log = LoggerFactory.getLogger(AuditJobRunner::class.java)
    }
}

@Configuration(proxyBeanMethods = false)
internal class AuditConfiguration {
    @Bean
    fun auditHashing(mapper: JsonMapper): AuditHashing = AuditHashing(mapper)

    @Bean
    fun auditAnchorStore(
        properties: AuditProperties,
        mapper: JsonMapper,
    ): AuditAnchorStore =
        when (properties.anchorStore.type) {
            AnchorStoreType.FILESYSTEM -> FileSystemAuditAnchorStore(requireNotNull(properties.anchorStore.directory), mapper)
        }

    /** Seals new audit events every few seconds; an alert fires if sealing lags (guide §16.2). */
    @Bean
    fun auditSealingTask(
        runner: AuditJobRunner,
        properties: AuditProperties,
    ): RecurringTask<Void> =
        Tasks
            .recurring("platform.audit-sealing", Schedules.fixedDelay(properties.sealingInterval))
            .execute { _, _ -> runner.sealAllTenants() }

    /** Writes each tenant's chain head to write-once storage once a day. */
    @Bean
    fun auditAnchoringTask(runner: AuditJobRunner): RecurringTask<Void> =
        Tasks
            .recurring("platform.audit-anchoring", Schedules.daily(IST, ANCHOR_TIME))
            .execute { _, _ -> runner.anchorAllTenants() }

    private companion object {
        val ANCHOR_TIME: LocalTime = LocalTime.of(2, 0)
    }
}

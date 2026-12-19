package com.labos.platform.internal.audit

import com.github.kagkarlsson.scheduler.task.helper.RecurringTask
import com.github.kagkarlsson.scheduler.task.helper.Tasks
import com.github.kagkarlsson.scheduler.task.schedule.Schedules
import com.labos.platform.IST
import com.labos.platform.TenantExportPart
import com.labos.platform.internal.audit.AuditProperties.AnchorStoreType
import com.labos.platform.internal.jobs.TenantJobs
import org.jooq.DSLContext
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.stereotype.Component
import tools.jackson.databind.json.JsonMapper
import java.time.LocalTime

/** Runs the audit jobs for every tenant; [TenantJobs] sets each tenant before its transactions. */
@Component
internal class AuditJobRunner(
    private val tenantJobs: TenantJobs,
    private val sealer: AuditSealer,
    private val anchoring: AuditAnchoring,
    private val properties: AuditProperties,
) {
    fun sealAllTenants() =
        tenantJobs.forEachTenant("platform.audit-sealing") {
            do {
                val sealed = sealer.sealNextBatch()
            } while (sealed == properties.sealingBatchSize)
        }

    fun anchorAllTenants() = tenantJobs.forEachTenant("platform.audit-anchoring") { anchoring.anchorChainHead() }
}

@Configuration(proxyBeanMethods = false)
internal class AuditConfiguration {
    @Bean
    fun auditHashing(mapper: JsonMapper): AuditHashing = AuditHashing(mapper)

    /** The platform's tables and the audit chain, in the tenant export (ADR-091). */
    @Bean
    fun platformExportPart(
        dsl: DSLContext,
        hashing: AuditHashing,
        mapper: JsonMapper,
    ): TenantExportPart = PlatformExportPart(dsl, hashing, mapper)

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

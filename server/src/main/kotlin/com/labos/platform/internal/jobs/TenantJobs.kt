package com.labos.platform.internal.jobs

import com.labos.platform.Actor
import com.labos.platform.ActorContext
import com.labos.platform.TenantContext
import com.labos.platform.internal.db.TenantRepository
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component

/**
 * Runs a job's work for every tenant (implementation guide §5.5). Each tenant is set, with the
 * system as the actor, before that tenant's transactions start. One tenant's failure is logged and
 * never stops the others.
 */
@Component
internal class TenantJobs(
    private val tenants: TenantRepository,
) {
    fun forEachTenant(
        job: String,
        work: () -> Unit,
    ) {
        tenants.idsWithData().forEach { tenantId ->
            try {
                TenantContext.runAs(tenantId) { ActorContext.runAs(Actor.SYSTEM, work) }
            } catch (exception: Exception) {
                log.error("Job {} failed for tenant {}", job, tenantId, exception)
            }
        }
    }

    private companion object {
        val log = LoggerFactory.getLogger(TenantJobs::class.java)
    }
}

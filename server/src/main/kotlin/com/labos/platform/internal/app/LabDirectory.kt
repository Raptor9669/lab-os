package com.labos.platform.internal.app

import com.labos.platform.LabDetails
import com.labos.platform.Labs
import com.labos.platform.TenantContext
import com.labos.platform.internal.db.TenantRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** Answers other modules with the current lab's names. */
@Service
internal class LabDirectory(
    private val tenants: TenantRepository,
) : Labs {
    @Transactional(readOnly = true)
    override fun current(): LabDetails {
        val tenant = TenantContext.current()
        val record = checkNotNull(tenants.findById(tenant)) { "No tenant $tenant" }
        return LabDetails(record.slug, record.legalName, record.displayName)
    }
}

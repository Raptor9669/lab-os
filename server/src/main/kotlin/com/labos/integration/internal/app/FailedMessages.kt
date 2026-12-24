package com.labos.integration.internal.app

import com.labos.integration.internal.db.OutboundMessageRepository
import com.labos.integration.internal.domain.FailedMessage
import com.labos.platform.Listing
import com.labos.platform.Policy
import com.labos.platform.Purpose
import com.labos.platform.ResourceNotFound
import com.labos.platform.TenantContext
import com.labos.platform.TenantId
import com.labos.platform.Tenants
import org.springframework.stereotype.Service
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate

/**
 * Each lab's messages that failed for good, for our own team in the ops console (implementation
 * guide §12.1): the dead-letter list, to find a provider or template that is failing. It shows no
 * recipient and no values, and runs inside the lab's tenant context, so row-level security holds.
 */
@Service
internal class FailedMessages(
    private val policy: Policy,
    private val tenants: Tenants,
    private val messages: OutboundMessageRepository,
    transactionManager: PlatformTransactionManager,
) {
    private val readOnly = TransactionTemplate(transactionManager).apply { isReadOnly = true }

    fun ofLab(lab: TenantId): Listing<FailedMessage> {
        policy.require(IntegrationPermissions.VIEW_FAILED_MESSAGES, Purpose.SUPPORT)
        tenants.find(lab) ?: throw ResourceNotFound("tenant")
        return TenantContext.runAs(lab) { checkNotNull(readOnly.execute { Listing.first(LIST_SIZE, messages::failed) }) }
    }

    private companion object {
        const val LIST_SIZE = 100
    }
}

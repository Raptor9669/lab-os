package com.labos.platform

import org.springframework.transaction.support.TransactionSynchronizationManager

/**
 * The tenant the current code runs for (implementation guide §5.6, §6.3).
 *
 * The security filter sets it for each request, and jobs and event listeners set it with
 * [runAs]. Every transaction copies it into the database session, where row-level security
 * filters every query by it. With no tenant set, tenant tables return nothing.
 *
 * Two rules keep a transaction from ever seeing the wrong tenant's rows:
 * - the tenant is set before a transaction starts, never inside one, because the transaction
 *   copies it only when it begins;
 * - code running for one tenant can't switch to another. Cross-tenant jobs loop over tenants and
 *   call [runAs] for each in turn.
 */
object TenantContext {
    private val current: ScopedValue<TenantId> = ScopedValue.newInstance()

    /** The current tenant. Throws [NoTenantContext] when none is set. */
    fun current(): TenantId = currentOrNull() ?: throw NoTenantContext()

    fun currentOrNull(): TenantId? = if (current.isBound) current.get() else null

    /** Runs [block] for [tenantId]. Start transactions inside the block, not around it. */
    fun <T> runAs(
        tenantId: TenantId,
        block: () -> T,
    ): T {
        val active = currentOrNull()
        check(active == null || active == tenantId) {
            "Code running for tenant $active cannot switch to tenant $tenantId"
        }
        check(active == tenantId || !TransactionSynchronizationManager.isActualTransactionActive()) {
            "Set the tenant before starting a transaction: the transaction began without it"
        }
        return ScopedValue.where(current, tenantId).call(ScopedValue.CallableOp<T, RuntimeException> { block() })
    }
}

/** Code that needs a tenant ran without one. This is a programming error, never a user error. */
class NoTenantContext : IllegalStateException("No tenant is set for this code. Use TenantContext.runAs.")

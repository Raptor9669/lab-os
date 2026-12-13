package com.labos.platform.internal.tenancy

import com.labos.platform.TenantContext
import org.springframework.jdbc.support.JdbcTransactionManager
import org.springframework.transaction.TransactionDefinition
import java.sql.Connection
import javax.sql.DataSource

/**
 * Starts every transaction by copying the current tenant into the database session
 * (implementation guide §6.3).
 *
 * Row-level security policies compare each row's tenant_id with `app.tenant_id`. The setting is
 * transaction-local (`set_config(..., true)`), so a pooled connection never carries one
 * request's tenant into the next. With no tenant in [TenantContext] it is set to the empty
 * string, which the policies read as NULL, so tenant tables return nothing: tenancy fails closed.
 *
 * Read-only transactions are also read-only in the database.
 */
class TenantAwareTransactionManager(
    dataSource: DataSource,
) : JdbcTransactionManager(dataSource) {
    init {
        isEnforceReadOnly = true
    }

    override fun prepareTransactionalConnection(
        con: Connection,
        definition: TransactionDefinition,
    ) {
        super.prepareTransactionalConnection(con, definition)
        con.prepareStatement(SET_TENANT).use { statement ->
            statement.setString(1, TenantContext.currentOrNull()?.value?.toString().orEmpty())
            statement.execute()
        }
    }

    private companion object {
        const val SET_TENANT = "select set_config('app.tenant_id', ?, true)"
    }
}
